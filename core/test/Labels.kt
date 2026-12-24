package app.kharcha.core

/** Counts only: how much of the spending has no category, and which ordinary business words those payees contain. */
internal fun labels(txns: List<Parsed>) {
    val out = txns.filter { it.direction == Direction.OUT && it.kind == Kind.NORMAL }
    val un = out.filter { Categorizer.categorize(it, "") == Categories.UNLABELLED }
    val by = un.groupBy { TextTools.merchantKey(it.vpa, it.counterparty) ?: "?" }.values.sortedByDescending { it.size }
    println("\n=== LABELS: ${un.size} of ${out.size} unlabelled, ${by.size} payees")
    for (n in listOf(5, 10, 20, 40, 80, 150)) println("  labelling the top $n payees covers ${by.take(n).sumOf { it.size }} payments (${by.take(n).sumOf { it.size } * 100 / maxOf(1, un.size)}%)")
    println("  payees paid once: ${by.count { it.size == 1 }}")
    println("  by amount: " + un.groupingBy { p -> when { p.amountPaise <= 50_00 -> "to 50"; p.amountPaise <= 200_00 -> "to 200"; p.amountPaise <= 1000_00 -> "to 1000"; p.amountPaise <= 5000_00 -> "to 5000"; else -> "more" } }.eachCount())
    println("  by account: " + un.groupingBy { "${it.account?.bank}/${it.account?.type}" }.eachCount())
    println("  VPA kinds: " + un.groupingBy { p -> p.vpa?.let { v -> val u = v.substringBefore('@'); when { u.startsWith("paytm") -> "paytm shop QR"; Regex("^q\\d+").containsMatchIn(u) -> "phonepe shop QR"; u.startsWith("bharatpe") -> "bharatpe shop QR"; u.startsWith("vyapar") -> "vyapar shop QR"; u.startsWith("gpay-") -> "gpay shop QR"; Regex("^\\d{10}").containsMatchIn(u) -> "phone number"; u.contains("razorpay") || u.contains("rzp") -> "razorpay"; else -> "other" } } ?: "none" }.eachCount())
    val words = """store stores mart traders trading enterprise enterprises kirana general provision medical medicos pharmacy chemist hospital clinic diagnostics restaurant foods food cafe coffee tea chai sweets sweet bakery bakers dhaba
        hotel kitchen juice snacks corner point fruits fruit vegetable vegetables sabzi dairy milk bhandar petroleum petrol fuel filling service station parking metro rail railway travels travel cab auto taxi salon hair beauty spa unisex laundry dry cleaners electric electricals electronics mobile
        telecom communication stationery book books garments fashion textiles footwear shoes hardware sanitary paints furniture gym fitness sports school college academy institute society apartment residency maintenance rent housing private limited pvt ltd llp india technologies solutions services
        wine wines liquor beer bar pan paan cigarette tobacco momos pizza burger chicken mutton meat fish egg eggs roll rolls biryani dosa south indian chinese lassi ice cream shake kulfi pani puri chaat nursery plants flowers florist gift gifts toys jewellers opticals optical eye dental pathology labs lab
        super bazaar bazar market departmental grocery daily needs fresh farm organic agro water gas bill broadband internet cable recharge courier logistics movers packers insurance finance capital securities mutual fund broking bank card club play games cinema theatre events tickets
        amazon flipkart myntra swiggy zomato zepto blinkit bistro instamart uber ola rapido irctc google apple microsoft github cursor vercel netflix spotify airtel jio decathlon lenskart nykaa apollo tata reliance dmart starbucks dominos kfc cred slice groww zerodha cloud software digital media studio labs ai openai anthropic
        urban company fastag toll municipal corporation police challan government temple mandir trust foundation donation smoke hookah lounge brewery pub""".trim().split(Regex("\\s+")).toSet()
    fun tokens(p: Parsed) = (p.counterparty.orEmpty() + " " + p.vpa?.substringBefore('@').orEmpty()).lowercase().split(Regex("[^a-z]+")).filter { it in words }.toSet()
    val c = HashMap<String, IntArray>()
    by.forEach { g -> g.flatMap { tokens(it) }.toSet().forEach { w -> c.getOrPut(w) { IntArray(2) }.let { it[0]++; it[1] += g.size } } }
    println("  words in unlabelled payees (payees/payments): " + c.entries.sortedByDescending { it.value[1] }.take(90).joinToString { "${it.key} ${it.value[0]}/${it.value[1]}" })
    println("  payees with no business word: ${by.count { g -> g.none { tokens(it).isNotEmpty() } }}, payments: ${by.filter { g -> g.none { tokens(it).isNotEmpty() } }.sumOf { it.size }}")
    println("  categories now: " + out.groupingBy { Categorizer.categorize(it, "") }.eachCount().entries.sortedByDescending { it.value }.joinToString { "${it.key} ${it.value}" })
}

/** How many alerts fall in each amount range, per bank and wording. A bank that skips small payments shows an empty range. */
internal fun sizes(txns: List<Pair<RawMessage, Parsed>>) {
    println("\n=== AMOUNT RANGES (under 50 / 50-99 / 100-499 / 500+)")
    txns.groupBy { (m, p) -> "${p.account?.bank}/${p.account?.type} ${p.direction} \"${m.body.filter { it.isLetter() || it == ' ' }.trim().take(12)}\"" }
        .filter { it.value.size >= 10 }.toSortedMap().forEach { (k, v) ->
            fun n(r: LongRange) = v.count { it.second.amountPaise in r }
            println("  $k: ${n(0L..4999L)} / ${n(5000L..9999L)} / ${n(10000L..49999L)} / ${n(50000L..Long.MAX_VALUE)}")
        }
}
