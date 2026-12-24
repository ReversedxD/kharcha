package app.kharcha.core

object Categories {
    const val UNLABELLED = "Needs label"
    /** UPI payments to a person, or to a shop whose UPI name is its owner's. Nobody has to label these by hand. */
    const val UPI = "UPI transaction"
    const val CASH = "Cash"
    const val INVESTMENTS = "Investments"
    const val FEES = "Fees & charges"

    val spending = listOf(
        "Food & dining", "Groceries", "Transport", "Travel", "Shopping", "Bills & utilities", "Rent & home",
        "Entertainment", "Subscriptions", "Health", "Personal care", "Education", "Family", "Friends & shared costs", FEES,
        INVESTMENTS, UPI, CASH, "Other",
    )
    /** Categories the app falls back to. A better name may replace them. */
    val automatic = setOf(UNLABELLED, UPI, "From people")

    val income = listOf("Salary", "From family", "From people", "Interest", "Cashback", "Other income")
}

object Categorizer {
    // First match wins, so specific words come before general ones.
    private val rules: List<Pair<String, String>> = listOf(
        "Groceries" to "blinkit|grofers|zepto|instamart|bigbasket|big basket|dmart|d mart|jiomart|kirana|supermarket|super market|provision|vegetable|fruits?|dairy|milk|country delight|licious|liquors?|wines?|freshtohome|reliance fresh|reliance smart|more retail|spencers?|nature'?s basket|grocery|general store",
        "Food & dining" to "swiggy|zomato|bistro|foods|kulfi|lassi|momos?|rolls?|paan|pan shop|pan palace|dosa|idli|chaat|shake|eatclub|eatsure|dominos?|pizza|mcdonald|kfc|burger|subway|starbucks|coffee|cafe|chai|tea|restaurant|resto|dhaba|biryani|bakery|bakers?|sweets?|juice|ice ?cream|hotel|food|kitchen|canteen|mess|tiffin|bhojnalaya|barbeque|haldiram|chaayos|dineout|snacks?|bar|brew|udupi",
        "Travel" to "makemytrip|travels?|goibibo|cleartrip|ixigo|yatra|easemytrip|indigo|interglobe|air india|akasa|spicejet|vistara|irctc|redbus|abhibus|oyo|airbnb|booking\\.?com|agoda|airlines?|scapia|zostel",
        "Transport" to "uber|ola|olacabs|rapido|namma yatri|metro|dmrc|bmrcl|bmtc|best undertaking|petrol|petroleum|fuel|filling station|hpcl|bpcl|iocl|indian ?oil|hp pay|shell|fastag|parking|toll|auto|taxi|cabs?|blusmart|yulu|railways?|uts",
        "Subscriptions" to "netflix|cursor|vercel|figma|midjourney|perplexity|jiocinema|crunchyroll|spotify|hotstar|jiohotstar|prime video|youtube|google play|google one|apple|icloud|openai|chatgpt|anthropic|claude|sonyliv|zee5|audible|notion|github|microsoft|adobe|canva|linkedin",
        "Entertainment" to "bookmyshow|book my show|pvr|inox|cinepolis|district|steam|playstation|xbox|gaming|games?|cinema|theatre",
        "Shopping" to "amazon|flipkart|myntra|ajio|meesho|nykaa fashion|tata cliq|croma|reliance digital|vijay sales|decathlon|ikea|zara|h&m|uniqlo|westside|zudio|pantaloons|lifestyle|shoppers stop|max fashion|snapdeal|firstcry|lenskart|titan|tanishq|garments?|textiles?|footwear|electronics|mobiles?|store|mart|mall|fashion",
        "Health" to "apollo|pharmeasy|1mg|netmeds|medplus|pharmacy|pharma|medicals?|medicos?|chemist|hospital|clinic|diagnostics?|lab|labs|practo|dental|doctor|cult\\.?fit|cure\\.?fit|gym|fitness",
        "Bills & utilities" to "airtel|jio|vodafone|vi|bsnl|electricity|bescom|msedcl|mahavitaran|tata power|adani|bses|torrent power|tneb|tangedco|uppcl|gas|indane|bharatgas|igl|mgl|broadband|act fibernet|hathway|recharge|dth|tata play|water|bbps|billdesk|insurance|lic|policybazaar|acko|digit",
        "Rent & home" to "rent|nobroker|landlord|housing|maintenance|mygate|society|urban company|urbanclap|furlenco|rentomojo|hardware|plumb\\w*|electrician|laundry",
        "Personal care" to "salon|beauty|saloon|parlour|parlor|spa|barber|hair|nykaa|unisex|looks|enrich",
        "Education" to "school|college|university|udemy|coursera|unacademy|byju\\w*|upgrad|books?|stationery|academy|tuition|kindle|xerox",
        Categories.INVESTMENTS to "zerodha|groww|upstox|angel ?one|kuvera|indmoney|smallcase|mutual fund|sip|nse clearing|indian clearing corp|iccl|bse|nsdl|ppf|nps|coin|dhan|etmoney|paytm money",
        "Fees & charges" to "charges?|annual fee|joining fee|late fee|penalty|gst|interest|finance charge|markup",
    )
    /** A registered company is not a person, so those still ask for a label. */
    private val company = Regex("(?i)\\b(pvt|private|ltd|limited|llp|enterprises?|services?|traders|trading|agency|agencies|solutions|technologies|industries|corporation|company|india)\\b")
    private val compiled = rules.map { (c, w) -> c to Regex("(?<![a-z0-9])(?:$w)(?![a-z0-9])", RegexOption.IGNORE_CASE) }

    fun byKeyword(name: String?, vpa: String?): String? {
        val text = listOfNotNull(name, vpa?.substringBefore('@')?.replace(Regex("[._\\-\\d]+"), " ")).joinToString(" ")
        if (text.isBlank()) return null
        return compiled.firstOrNull { it.second.containsMatchIn(text) }?.first
    }

    /** [rawText] helps with income, where the purpose is in the message and not in the name. */
    fun categorize(p: Parsed, rawText: String): String {
        if (p.kind == Kind.CASH_WITHDRAWAL) return Categories.CASH
        if (p.direction == Direction.OUT && p.account?.type == AccountType.WALLET && p.account.bank?.endsWith("FASTag") == true) return "Transport"
        if (p.direction == Direction.OUT || p.kind == Kind.REFUND) return byKeyword(p.counterparty, p.vpa) ?: if (p.viaUpi && p.direction == Direction.OUT && !company.containsMatchIn(p.counterparty.orEmpty())) Categories.UPI else Categories.UNLABELLED
        val t = rawText.lowercase()
        return when {
            Regex("\\bsal(ary)?\\b").containsMatchIn(t) -> "Salary"
            Regex("\\bcash ?back\\b").containsMatchIn(t) -> "Cashback"
            Regex("\\binterest\\b|\\bint\\.? ?pd\\b").containsMatchIn(t) -> "Interest"
            p.viaUpi && (p.counterparty != null || p.vpa != null) && byKeyword(p.counterparty, p.vpa) == null -> "From people"
            else -> Categories.UNLABELLED
        }
    }
}
