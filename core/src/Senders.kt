package app.kharcha.core

/** Decides whether a sender is allowed to create transactions, and which bank it speaks for. */
object Senders {
    data class Trust(val trusted: Boolean, val bank: String?, val wallet: Boolean = false)

    private val NO = Trust(false, null)

    // Start of the SMS header (the part after "VM-") to bank name. Longer entries come before shorter ones.
    private val smsHeaders = listOf(
        "HDFC" to "HDFC Bank", "ICICI" to "ICICI Bank",
        "SBICRD" to "SBI Card", "SBICARD" to "SBI Card", "MYSBIC" to "SBI Card", "SBI" to "SBI", "ATMSBI" to "SBI", "CBSSBI" to "SBI",
        "AXIS" to "Axis Bank", "SCAPIA" to "Scapia", "SCPIA" to "Scapia", "FEDBNK" to "Federal Bank", "FEDBK" to "Federal Bank", "FEDFIB" to "Federal Bank", "FEDSCP" to "Scapia",
        "SLICE" to "Slice", "SLCE" to "Slice", "SLCBNK" to "Slice", "NESFB" to "Slice",
        "KOTAK" to "Kotak", "IDFC" to "IDFC First", "INDUS" to "IndusInd", "YESB" to "Yes Bank",
        "PNB" to "PNB", "CANB" to "Canara Bank", "BOB" to "Bank of Baroda", "AUBANK" to "AU Bank",
        "RBL" to "RBL Bank", "UNION" to "Union Bank", "AMEX" to "Amex", "ONECRD" to "OneCard",
    )
    // Insurers and fund houses that share a bank's name. They are not the bank.
    private val notBanks = Regex("^(ICICIL|ICICIP|ICICID|HDFCLI|HDFCER|HDFCLF|HDFCMF|HDFCSE|SBILIF|SBIGEN|SBIMFD|SBIMF|AXISMF|KOTAKL|KOTAKM)")
    private val wallets = listOf("PAYTM" to "Paytm", "IPAYTM" to "Paytm", "PHONPE" to "PhonePe", "PHONEP" to "PhonePe", "AMZNPY" to "Amazon Pay")

    // Order matters: sbicard before sbi.
    private val emailDomains = listOf(
        "hdfcbank.net" to "HDFC Bank", "hdfcbank.com" to "HDFC Bank", "hdfc.bank.in" to "HDFC Bank", "hdfcbank.bank.in" to "HDFC Bank",
        "icicibank.com" to "ICICI Bank", "icici.bank.in" to "ICICI Bank",
        "sbicard.com" to "SBI Card", "sbi.co.in" to "SBI", "sbi.bank.in" to "SBI",
        "axisbank.com" to "Axis Bank", "axis.bank.in" to "Axis Bank",
        "federalbank.co.in" to "Federal Bank", "federal.bank.in" to "Federal Bank", "scapia.cards" to "Scapia",
        "sliceit.com" to "Slice", "slice.bank.in" to "Slice", "slicebank.com" to "Slice",
        "kotak.com" to "Kotak", "idfcfirstbank.com" to "IDFC First", "indusind.com" to "IndusInd",
        "yesbank.in" to "Yes Bank", "rblbank.com" to "RBL Bank", "aubank.in" to "AU Bank", "getonecard.app" to "OneCard",
        "kotak.bank.in" to "Kotak", "kotakalert.bank.in" to "Kotak", "idfcfirst.bank.in" to "IDFC First", "axisbankmail.bank.in" to "Axis Bank",
        // Only RBI-regulated banks can register under bank.in.
        "bank.in" to null,
    )

    /** Domains the Gmail search asks for. Nothing else in the mailbox is fetched. */
    val mailDomains: List<String> = emailDomains.map { it.first }

    private val apps = mapOf(
        "com.phonepe.app" to "PhonePe", "net.one97.paytm" to "Paytm",
        "com.google.android.apps.nbu.paisa.user" to "Google Pay", "in.org.npci.upiapp" to "BHIM",
        "com.dreamplug.androidapp" to "CRED", "in.amazon.mShop.android.shopping" to "Amazon Pay",
        "com.snapwork.hdfc" to "HDFC Bank", "com.hdfcbank.payzapp" to "HDFC Bank",
        "com.csam.icici.bank.imobile" to "ICICI Bank", "com.sbi.lotusintouch" to "SBI", "com.sbi.upi" to "SBI",
        "com.ge.capital.konysbiapp" to "SBI Card", "com.axis.mobile" to "Axis Bank", "com.fedmobile" to "Federal Bank",
    )
    private val payApps = setOf("PhonePe", "Paytm", "Google Pay", "BHIM", "CRED", "Amazon Pay")

    /** Messaging apps are watched because some banks now send alerts over RCS, which is not in the SMS inbox. */
    val messagingApps = setOf(
        "com.google.android.apps.messaging", "com.samsung.android.messaging", "com.android.mms", "com.oneplus.mms",
    )

    fun isWatchedApp(pkg: String, label: String): Boolean =
        pkg in apps || pkg in messagingApps || Regex("""\b(scapia|slice)\b""", RegexOption.IGNORE_CASE).containsMatchIn(label)

    fun trust(m: RawMessage): Trust = when (m.source) {
        Source.SMS -> sms(m.sender)
        Source.EMAIL -> email(m.sender)
        Source.APP -> app(m)
        Source.MANUAL -> Trust(true, null)
    }

    fun sms(sender: String): Trust {
        val s = sender.trim().uppercase()
        // Banks use letter headers. A phone number claiming to be a bank is a scam or a friend.
        if (s.count { it.isLetter() } < 3) return NO
        if (s.endsWith("-P")) return NO // telecom suffix for promotional messages
        val core = s.replace(Regex("^[A-Z]{2}-"), "").replace(Regex("-[A-Z]$"), "")
        wallets.firstOrNull { core.contains(it.first) }?.let { return Trust(true, it.second, wallet = true) }
        if (notBanks.containsMatchIn(core)) return Trust(true, null)
        return Trust(true, smsHeaders.firstOrNull { core.startsWith(it.first) }?.second)
    }

    fun email(from: String): Trust {
        val addr = Regex("<([^>]+)>").findAll(from).lastOrNull()?.groupValues?.get(1) ?: from
        val domain = addr.trim().lowercase().substringAfterLast('@', "")
        // Banks send adverts from their own subdomains, separate from alerts.
        if (Regex("^(mail(?=\\.kotakalert)|offers?|mailers?|promo\\w*|promotions?|marketing|news\\w*|campaigns?|deals|custcomm|customer|customercomm)\\.").containsMatchIn(domain)) return NO
        val hit = emailDomains.firstOrNull { domain == it.first || domain.endsWith("." + it.first) } ?: return NO
        return Trust(true, hit.second)
    }

    private fun app(m: RawMessage): Trust {
        if (m.sender in messagingApps) {
            // Title is the conversation name. Accept only bank headers and names, never people.
            val t = m.title.trim()
            val isHeader = Regex("^[A-Z]{2}-[A-Za-z0-9]{3,9}(-[STG])?$").matches(t)
            val bank = bankFromText(t)
            return if (isHeader) sms(t) else if (bank != null) Trust(true, bank) else NO
        }
        val name = apps[m.sender] ?: bankFromText(m.sender) ?: return Trust(true, null)
        return if (name in payApps) Trust(true, name, wallet = true) else Trust(true, name)
    }

    private val names = listOf(
        "scapia" to "Scapia", "federal bank" to "Federal Bank", "hdfc" to "HDFC Bank", "icici" to "ICICI Bank",
        "sbi card" to "SBI Card", "sbi credit card" to "SBI Card", "state bank of india" to "SBI", "sbi" to "SBI",
        "axis bank" to "Axis Bank", "slice" to "Slice", "kotak" to "Kotak", "idfc" to "IDFC First", "indusind" to "IndusInd",
    )

    fun bankFromText(text: String): String? {
        val t = text.lowercase()
        return names.filter { Regex("(?<![a-z])" + Regex.escape(it.first) + "(?![a-z])").containsMatchIn(t) }
            .minByOrNull { t.indexOf(it.first) }?.second
    }
}
