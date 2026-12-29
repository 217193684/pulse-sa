package za.co.moneycoach.data

enum class Kind { NEED, WANT, INCOME, MOVE }

data class Cat(val key: String, val label: String, val emoji: String, val kind: Kind, val pot: String = "")

object Cats {
    val all = listOf(
        Cat("rent", "Rent", "🏠", Kind.NEED),
        Cat("groceries", "Groceries", "🛒", Kind.NEED),
        Cat("insurance", "Car insurance", "🚗", Kind.NEED),
        Cat("electricity", "Electricity", "💡", Kind.NEED),
        Cat("wifi", "Wifi", "📶", Kind.NEED),
        Cat("petrol", "Petrol", "⛽", Kind.NEED),
        Cat("airtime", "Airtime & data", "📱", Kind.NEED),
        Cat("tracker", "Tracker", "📍", Kind.NEED),
        Cat("claude", "Claude", "🤖", Kind.NEED),
        Cat("playstation", "PlayStation", "🎮", Kind.NEED),
        Cat("water", "Water", "💧", Kind.NEED),
        Cat("care", "Pharmacy & toiletries", "🧴", Kind.NEED),
        Cat("bankfee", "Bank fees", "🏦", Kind.NEED),
        Cat("takeaways", "Takeaways", "🍔", Kind.WANT, "treats"),
        Cat("treats", "Snacks & treats", "🍫", Kind.WANT, "treats"),
        Cat("gym", "Gym", "🥊", Kind.WANT, "gym"),
        Cat("fun", "Going out", "🎬", Kind.WANT, "life"),
        Cat("shopping", "Shopping", "🛍️", Kind.WANT, "life"),
        Cat("apps", "Apps & subscriptions", "📲", Kind.WANT, "life"),
        Cat("people", "Money to people", "🤝", Kind.WANT, "life"),
        Cat("cash", "Cash withdrawals", "🏧", Kind.WANT, "life"),
        Cat("other", "Unclear — sort me", "❓", Kind.WANT, "life"),
        Cat("income", "Income", "💰", Kind.INCOME),
        Cat("savings", "To savings", "🐷", Kind.MOVE),
        Cat("transfer", "Own transfer", "🔁", Kind.MOVE),
    )
    private val byKey = all.associateBy { it.key }
    fun get(key: String): Cat = byKey[key] ?: byKey.getValue("other")
    val needs get() = all.filter { it.kind == Kind.NEED }
    val wants get() = all.filter { it.kind == Kind.WANT }

    /** Pots the leftover is split into. Trip and buffer are savings; the rest are spending pots. */
    val pots = listOf(
        Pot("trip", "Trip fund", "✈️", true),
        Pot("buffer", "Safety buffer", "🛟", true),
        Pot("life", "Life now", "🎣", false),
        Pot("treats", "Treats", "🍔", false),
        Pot("gym", "Gym", "🥊", false),
    )

    /** Shops that sell everything, so the shop name alone can't say what the money was for. */
    val mixed = Regex(
        "CHECKERS|SHOPRITE|PNP|PICK N PAY|SPAR|WOOLWORTHS|TAKEALOT|MAKRO|GAME |DISCHEM|DIS-CHEM|CLICKS|SHELL|ENGEN|CALTEX|ASTRON|SASOL|(^|[^A-Z])BP |TOTALENERGIES|PAYFLEX|BOXER|USAVE|OK FOODS|PEP |MR PRICE|AMAZON|TEMU|SHEIN|E AND R MOTOR",
        RegexOption.IGNORE_CASE,
    )

    /** Generic shop-name rules. Personal ones (landlord, people) come from the setup paste. */
    val defaultRules: List<Pair<Regex, String>> = listOf(
        "CHECKERS|SHOPRITE|(^|[^A-Z])SPAR|PNP|PICK N PAY|WOOLWORTHS|BOXER|USAVE|FOOD LOVER|OK FOODS|SUPERSPAR|OBC |BUTCHER|MEAT" to "groceries",
        "MR D|UBER ?EA|KFC|(^|[^A-Z])BK |SUSHI|MILKY LANE|KING PIE|FISH(?!ING)|SMASH|DEBONAIRS|ROCOMAMAS|MUGG|BEAN|KAUAI|REFRESHI|MCD|MC ?DONALD|NANDO|STEERS|DEBONAIR|WIMPY|ROMAN|BURGER|FISHAWAYS|CHICKEN LICKEN|GALITOS|PIZZA|SPUR|OCEAN BASKET|STARBUCKS|VIDA|SEATTLE" to "takeaways",
        "OUTSURANCE|SANTAM|DISCOVERY INS|KING PRICE|BUDGET INS|MIWAY|DIAL DIRECT" to "insurance",
        "(^|[^A-Z])RAIN([^A-Z]|$)|TELKOM|AFRIHOST|VUMA|OPENSERVE|COOL IDEAS|WEBAFRICA|MWEB" to "wifi",
        "MATRIX|CARTRACK|NETSTAR|TRACKER" to "tracker",
        "SHELL|ENGEN|CALTEX|ASTRON|SASOL|TOTALENERGIES|TOTAL |BP |E AND R MOTOR|PETROPORT" to "petrol",
        "CLAUDE|ANTHROPIC|GOOGLE CLA|GOOGLE \\*CL" to "claude",
        "PLAYSTATIO|PLAYSTATION|SONY" to "playstation",
        "PAYFLEX|POSTNET|KASE ARTIST|TAKEALOT|TEMU|SHEIN|AMAZON|MAKRO|GAME |INCREDIBLE|HIFI|MR PRICE|PEP |ACKERMANS|SPORTSMANS|TOTALSPORTS|BUILDERS|CASHBUILD|LEROY|MRPRICE|TEKKIE|SPORTSCENE|EDGARS|-EDG " to "shopping",
        "NETFLIX|SPOTIFY|SHOWMAX|DSTV|YOUTUBE|APPLE\\.COM|GOOGLE|MICROSOFT|NEON\\.TECH|VERCEL|GITHUB|CANVA|OPENAI|DISNEY|ELEVENLABS|NOVO42|GOOGLE TRU|GOOGLE BAD|GOOGLE VIKI|SABC TV" to "apps",
        "STERKINEKO|STER KINEKO|NU METRO|GRAND ?WEST|COMPUTICKET|QUICKET|WEBTICKETS|BOWLING|LOTTO|LOTTERY|HOLLYWOODBETS|BETWAY|SUPABETS|POOLBAR|QUICKE( |$)|UBER|BOLT( |$)" to "fun",
        "DISCHEM|DIS-CHEM|CLICKS|PHARM" to "care",
        "DAILIS|VALLEY SU|SPAZA|TUCKSHOP|VENDING|FREEDOMSU|SUPERIOR SU" to "treats",
        "(^|[^A-Z])FEE([^A-Z]|$)|CHARGE|INTERNATIONAL|INTL TRANS|EXCESS INTEREST|CARD REPLACEM" to "bankfee",
        "WATER|MUNICIPAL|CITY OF CAPE TOWN" to "water",
        "MUAY|(^|[^A-Z])MMA([^A-Z]|$)|(^|[^A-Z])GYM|VIRGIN ACTIVE|PLANET FITNESS|FITNESS" to "gym",
        "SALARY|MAGTAPE|PAYROLL|WAGES" to "income",
        "^\\d{4,8} \\d{4}-\\d{2}-\\d{2}T|^SBSA \\d{4}-|(^|[^A-Z])ATM([^A-Z]|$)|CASH WITHDRAWAL|AUTOBANK" to "cash",
    ).map { Regex(it.first, RegexOption.IGNORE_CASE) to it.second }
}

data class Pot(val key: String, val label: String, val emoji: String, val isSaving: Boolean)
