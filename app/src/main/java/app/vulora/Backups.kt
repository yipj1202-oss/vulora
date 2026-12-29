package app.vulora

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

private const val fileLimit = 15 * 1024 * 1024
enum class BackupFormat(val label: String, val mime: String, val extension: String) {
    JSON("JSON", "application/json", "json"),
    CSV("CSV", "text/csv", "csv"),
    ENCRYPTED("加密备份", "application/octet-stream", "vulora")
}

class Backups(private val context: Context, private val ledger: Ledger) {
    private val previous = AtomicFile(File(context.noBackupFilesDir, "previous-ledger"))
    fun hasPrevious() = previous.baseFile.exists()

    suspend fun export(uri: Uri, format: BackupFormat, password: CharArray) {
        val snapshot = ledger.snapshot()
        val data = when (format) {
            BackupFormat.JSON -> encodeJson(snapshot)
            BackupFormat.CSV -> encodeCsv(snapshot).encodeToByteArray()
            BackupFormat.ENCRYPTED -> PortableBackup.encrypt(encodeJson(snapshot), password)
        }
        require(data.size <= fileLimit) { "账本超过单个备份的大小限制。" }
        checkNotNull(context.contentResolver.openOutputStream(uri, "wt")) { "无法写入所选文件。" }
            .use { it.write(data) }
    }

    suspend fun import(uri: Uri, format: BackupFormat, password: CharArray) {
        val data = checkNotNull(context.contentResolver.openInputStream(uri)) { "无法打开所选文件。" }
            .use { it.readBounded() }
        val snapshot = when (format) {
            BackupFormat.JSON -> decodeJson(data)
            BackupFormat.CSV -> decodeCsv(data.decodeToString(throwOnInvalidSequence = true))
            BackupFormat.ENCRYPTED -> decodeJson(PortableBackup.decrypt(data, password))
        }
        ledger.restore(snapshot, ::savePrevious)
    }

    suspend fun restorePrevious() {
        val data = previous.openRead().use { it.readBounded() }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        require(data.size >= 28)
        cipher.init(Cipher.DECRYPT_MODE, deviceKey(), GCMParameterSpec(128, data, 0, 12))
        ledger.restore(decodeJson(cipher.doFinal(data, 12, data.size - 12)), ::savePrevious)
    }

    private fun savePrevious(snapshot: LedgerSnapshot) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, deviceKey()) }
        val data = cipher.iv + cipher.doFinal(encodeJson(snapshot))
        require(cipher.iv.size == 12 && data.size <= fileLimit)
        val stream = previous.startWrite()
        try {
            stream.write(data)
            previous.finishWrite(stream)
        } catch (e: Exception) {
            previous.failWrite(stream)
            throw e
        }
    }

    private fun deviceKey(): SecretKey {
        val alias = "vulora.restore.v1"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            generateKey()
        }
    }
}

object PortableBackup {
    private val magic = "VULORA01".encodeToByteArray()
    private val random = SecureRandom()
    private const val saltSize = 16
    private const val nonceSize = 12

    fun encrypt(data: ByteArray, password: CharArray): ByteArray {
        val salt = ByteArray(saltSize).also(random::nextBytes)
        val nonce = ByteArray(nonceSize).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(password, salt), GCMParameterSpec(128, nonce))
        val header = magic + salt + nonce
        cipher.updateAAD(header)
        return header + cipher.doFinal(data)
    }

    fun decrypt(data: ByteArray, password: CharArray): ByteArray {
        val headerSize = magic.size + saltSize + nonceSize
        require(data.size >= headerSize + 16 && data.copyOfRange(0, magic.size).contentEquals(magic)) { "无法识别此加密备份。" }
        val salt = data.copyOfRange(magic.size, magic.size + saltSize)
        val nonce = data.copyOfRange(magic.size + saltSize, headerSize)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(password, salt), GCMParameterSpec(128, nonce))
        cipher.updateAAD(data, 0, headerSize)
        return cipher.doFinal(data, headerSize, data.size - headerSize)
    }

    private fun key(password: CharArray, salt: ByteArray): SecretKey {
        require(password.size in 8..128) { "备份密码需要 8 至 128 个字符。" }
        val spec = PBEKeySpec(password, salt, 600_000, 256)
        return try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            try { SecretKeySpec(bytes, "AES") } finally { bytes.fill(0) }
        } finally {
            spec.clearPassword()
        }
    }
}

private fun InputStream.readBounded(): ByteArray {
    val output = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(16_384)
    while (true) {
        val count = read(buffer)
        if (count == -1) return output.toByteArray()
        require(output.size() + count <= fileLimit) { "备份文件太大。" }
        output.write(buffer, 0, count)
    }
}

private fun encodeJson(snapshot: LedgerSnapshot): ByteArray {
    val wallets = JSONArray()
    snapshot.wallets.forEach {
        wallets.put(JSONObject().put("id", it.id).put("name", it.name).put("type", it.type).put("openingSen", it.opening)
            .put("interestBasisPoints", it.interestBasisPoints).put("interestStart", it.interestStart)
            .put("interestDays", it.interestDays))
    }
    val entries = JSONArray()
    snapshot.entries.forEach {
        entries.put(JSONObject().put("id", it.id).put("kind", it.kind).put("amountSen", it.amount)
            .put("walletId", it.walletId).put("toId", it.toId ?: JSONObject.NULL).put("day", it.day)
            .put("category", it.category).put("note", it.note).put("tag", it.tag))
    }
    return JSONObject().put("app", "vulora").put("version", 1).put("currency", "MYR")
        .put("wallets", wallets).put("entries", entries).addBills(snapshot.book).toString().encodeToByteArray()
}

private fun decodeJson(data: ByteArray): LedgerSnapshot {
    val json = JSONObject(data.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF"))
    require(json.getString("app") == "vulora" && json.get("version").toString() in setOf("1", "2") && json.getString("currency") == "MYR") {
        "请选择 vulora 导出的 MYR 备份。"
    }
    val wallets = json.getJSONArray("wallets")
    val entries = json.getJSONArray("entries")
    return LedgerSnapshot(
        List(wallets.length()) { i ->
            val item = wallets.getJSONObject(i)
            Wallet(item.getString("id"), item.getString("name"), item.getString("type"), item.get("openingSen").toString().toLong(),
                item.optInt("interestBasisPoints"), item.optLong("interestStart"), item.optInt("interestDays"))
        },
        List(entries.length()) { i ->
            val item = entries.getJSONObject(i)
            Entry(item.getString("id"), item.getString("kind"), item.get("amountSen").toString().toLong(),
                item.getString("walletId"), if (item.isNull("toId")) null else item.getString("toId"),
                item.get("day").toString().toLong(), item.getString("category"), item.getString("note"), item.optString("tag", ""))
        },
        json.readBills()
    )
}

private val csvHeader = listOf("vulora_v1_myr", "id", "name", "type", "opening_sen", "amount_sen", "wallet_id", "to_id", "epoch_day", "category", "note")
private val csvInterestHeader = listOf("vulora_v2_myr") + csvHeader.drop(1) +
    listOf("interest_basis_points", "interest_start", "interest_days")

private val csvTagHeader = listOf("vulora_v3_myr") + csvInterestHeader.drop(1) + "tag"

private val csvBillHeader = listOf("vulora_v4_myr") + csvTagHeader.drop(1) +
    listOf("auto_day", "created_ms", "entry_id", "included")

fun encodeCsv(snapshot: LedgerSnapshot): String = buildString {
    fun row(fields: List<String>) {
        append(fields.joinToString(",") { field -> "\"" + field.replace("\"", "\"\"") + "\"" })
        append("\r\n")
    }
    val withBills = snapshot.book.bills.isNotEmpty()
    val tags = withBills || snapshot.entries.any { it.tag.isNotEmpty() }
    val includesInterest = tags || snapshot.wallets.any { it.interestBasisPoints != 0 }
    fun ledgerRow(fields: List<String>) = row(if (withBills) fields + List(4) { "" } else fields)
    row(if (withBills) csvBillHeader else if (tags) csvTagHeader else if (includesInterest) csvInterestHeader else csvHeader)
    snapshot.wallets.forEach {
        val fields = listOf("WALLET", it.id, spreadsheetText(it.name), it.type, it.opening.toString(), "", "", "", "", "", "")
        ledgerRow(if (includesInterest) fields + listOf(it.interestBasisPoints.toString(), it.interestStart.toString(),
            it.interestDays.toString()) + (if (tags) listOf("") else emptyList()) else fields)
    }
    snapshot.entries.forEach {
        val fields = listOf(it.kind, it.id, "", "", "", it.amount.toString(), it.walletId, it.toId.orEmpty(),
            it.day.toString(), spreadsheetText(it.category), spreadsheetText(it.note))
        ledgerRow(if (includesInterest) fields + listOf("", "", "") + (if (tags) listOf(spreadsheetText(it.tag)) else emptyList()) else fields)
    }
    snapshot.book.toCsv(::spreadsheetText, ::row)
}

private fun spreadsheetText(value: String): String =
    if (value.trimStart().firstOrNull() in listOf('=', '+', '-', '@', '\'') || value.startsWith('\t') || value.startsWith('\r'))
        "'$value" else value

fun decodeCsv(text: String): LedgerSnapshot {
    val records = csvRows(text.removePrefix("\uFEFF"))
    val header = records.firstOrNull() ?: error("请选择 vulora 导出的 CSV 文件。")
    require(header == csvHeader || header == csvInterestHeader || header == csvTagHeader || header == csvBillHeader) { "请选择 vulora 导出的 CSV 文件。" }
    val withBills = header == csvBillHeader
    val includesInterest = header == csvInterestHeader || header == csvTagHeader || withBills
    val bills = mutableListOf<Bill>()
    val marks = mutableListOf<BillMark>()
    val wallets = mutableListOf<Wallet>()
    val entries = mutableListOf<Entry>()
    for (row in records.drop(1)) {
        require(row.size == header.size) { "CSV 列数不正确。" }
        if (withBills && row[0] == "BILL") {
            bills += Bill(row[1], row[2].removePrefix("'"), row[15].takeIf { it.isNotEmpty() }?.toLong(), row[16].toLong())
        } else if (withBills && row[0] == "BILL_MARK") {
            marks += BillMark(row[1], row[17], row[18].toBooleanStrict())
        } else if (row[0] == "WALLET") {
            val wallet = Wallet(row[1], row[2].removePrefix("'"), row[3], row[4].toLong())
            wallets += if (includesInterest) wallet.copy(interestBasisPoints = row[11].toInt(),
                interestStart = row[12].toLong(), interestDays = row[13].toInt()) else wallet
        } else {
            entries += Entry(row[1], row[0], row[5].toLong(), row[6], row[7].ifEmpty { null },
                row[8].toLong(), row[9].removePrefix("'"), row[10].removePrefix("'"), row.getOrNull(14)?.removePrefix("'").orEmpty())
        }
    }
    return LedgerSnapshot(wallets, entries, BillBook(bills, marks))
}

private fun csvRows(text: String): List<List<String>> {
    val records = mutableListOf<List<String>>()
    var row = mutableListOf<String>()
    val field = StringBuilder()
    var quoted = false
    var closed = false
    var index = 0
    fun endField() {
        row.add(field.toString())
        field.clear()
        closed = false
    }
    while (index < text.length) {
        val ch = text[index++]
        when {
            quoted && ch == '"' && text.getOrNull(index) == '"' -> { field.append('"'); index++ }
            quoted && ch == '"' -> { quoted = false; closed = true }
            quoted -> field.append(ch)
            ch == ',' -> endField()
            ch == '\n' || ch == '\r' -> {
                if (ch == '\r' && text.getOrNull(index) == '\n') index++
                endField()
                if (row.size > 1 || row.first().isNotEmpty()) records.add(row)
                row = mutableListOf()
            }
            closed -> error("CSV 引号后的分隔符无效。")
            ch == '"' -> { require(field.isEmpty()); quoted = true }
            else -> field.append(ch)
        }
    }
    require(!quoted) { "CSV 引号未闭合。" }
    if (row.isNotEmpty() || field.isNotEmpty() || closed) {
        endField()
        records.add(row)
    }
    return records
}
