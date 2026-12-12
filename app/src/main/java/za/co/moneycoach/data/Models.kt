package za.co.moneycoach.data

data class Txn(
    val id: Long = 0,
    val ts: Long,
    val date: String,          // yyyy-MM-dd
    val amount: Double,        // negative = money out, positive = money in
    val account: String,       // last 4 digits
    val merchant: String,
    val kind: String,          // card, prepaid, electricity, transfer, deposit, fee, cash, other
    val balance: Double?,      // balance the bank quoted in the alert
    val category: String,
    val source: String,        // email, manual, ai
    val raw: String = "",
    val key: String,           // unique id (email Message-ID)
    val note: String = "",
)

data class Card(
    val id: Long = 0,
    val tab: String,           // life, pitch, week, coach
    val title: String,
    val json: String,          // the full idea as JSON
    val status: String = "new",// new, approved, declined, later, done
    val createdAt: Long = System.currentTimeMillis(),
    val day: String = "",      // yyyy-MM-dd for week items
)

data class Point(val ts: Long, val lat: Double, val lng: Double)

data class Unread(val key: String, val ts: Long, val text: String)
