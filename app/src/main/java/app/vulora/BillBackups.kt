package app.vulora

import org.json.JSONArray
import org.json.JSONObject

// JSON v1 is still emitted when the optional bill collection is empty.
// v2 refuses silent downgrades in older readers that would discard bill links.
internal fun JSONObject.addBills(book: BillBook): JSONObject {
    if (book.bills.isEmpty()) return this
    val bills = JSONArray()
    book.bills.forEach { b ->
        bills.put(JSONObject().put("id", b.id).put("title", b.title)
            .put("autoDay", b.autoDay ?: JSONObject.NULL).put("created", b.created))
    }
    val links = JSONArray()
    book.marks.forEach { m ->
        links.put(JSONObject().put("billId", m.billId).put("entryId", m.entryId).put("included", m.included))
    }
    return put("version", 2).put("bills", bills).put("billMarks", links)
}

internal fun JSONObject.readBills(): BillBook {
    if (get("version").toString() == "1") return BillBook()
    val bills = getJSONArray("bills")
    val links = getJSONArray("billMarks")
    return BillBook(
        List(bills.length()) { i ->
            val obj = bills.getJSONObject(i)
            Bill(obj.getString("id"), obj.getString("title"),
                if (obj.isNull("autoDay")) null else obj.getLong("autoDay"), obj.getLong("created"))
        },
        List(links.length()) { i ->
            val obj = links.getJSONObject(i)
            BillMark(obj.getString("billId"), obj.getString("entryId"), obj.getBoolean("included"))
        })
}

internal fun BillBook.toCsv(escape: (String) -> String, emit: (List<String>) -> Unit) {
    bills.forEach { b ->
        val row = MutableList(19) { "" }
        row[0] = "BILL"
        row[1] = b.id
        row[2] = escape(b.title)
        row[15] = b.autoDay?.toString().orEmpty()
        row[16] = b.created.toString()
        emit(row)
    }
    marks.forEach { m ->
        val row = MutableList(19) { "" }
        row[0] = "BILL_MARK"
        row[1] = m.billId
        row[17] = m.entryId
        row[18] = m.included.toString()
        emit(row)
    }
}
