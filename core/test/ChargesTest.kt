package app.kharcha.core

import java.time.LocalDate
import kotlin.test.*

/** Made-up lines in the exact shapes the four banks use. */
class ChargesTest {
    private fun of(bank: String, t: String) = ChargeReader.read(t, bank).map { it.name to it.paise }

    @Test fun hdfc() {
        val t = """
            PREVIOUS STATEMENT DUES FINANCE CHARGES TOTAL AMOUNT DUE
            C10,000.00 C10,000.00 + C12,400.40 + C100.00 = C12,500.40
            03/12/2026| 14:05 EMI AMAZON PAY INDIA PRIVATE LIMITED C 24,000.00 l
            05/12/2026| 00:00 OFFUS EMI,PRIN NBR:3/6 00000123456 (Ref# ST263400012) C 4,000.00 l
            05/12/2026| 00:00 OFFUS EMI,INT NBR:3/6 00000123456 (Ref# ST263400013) C 212.50 l
            05/12/2026 | 00:00 IGST-VPS2634012345-RATE 18.0 -07 (Ref# ST263400014) C 38.25 l
            06/12/2026| 00:00 2% on all DCC Transaction (Ref# ST263400015) C 9.99 l
            07/12/2026 | 00:00 CONSOLIDATED FCY MARKUP FEE (Ref# VT263400016) C 41.00 l
            08/12/2026| 00:00 OFFUS EMI,PROCNG FEE,000123 (Ref# ST2634) C 199.00 l
            08/12/2026| 00:00 AGGREGATOR EMI - OFFUS CREDIT + C 24,000.00 l
            09/12/2026| 11:00 SCHOOL FEES PAYMENT DELHI C 9,000.00 l
            10/12/2026| 10:00 Cashback Redemption Fee (Ref# ST26) C 50.00 l
        """.trimIndent()
        assertEquals(listOf("EMI interest" to 212_50L, "GST on card charges" to 38_25L, "Foreign currency fee" to 9_99L, "Foreign currency fee" to 41_00L, "EMI processing fee" to 199_00L, "Cashback redemption fee" to 50_00L), of("HDFC Bank", t))
        val g = ChargeReader.group(ChargeReader.read(t, "HDFC Bank")).first { it.name == "Foreign currency fee" }
        assertEquals(50_99L, g.paise); assertEquals(2, g.lines.size); assertEquals(LocalDate.of(2026, 12, 7), g.day)
    }

    @Test fun icici() = assertEquals(listOf("EMI interest" to 180_20L, "GST on card charges" to 32_44L), of("ICICI Bank",
        "05/12/2026 12345678901 Principal Amount Amortization - <2/6> 0 2,000.00\n05/12/2026 12345678902 Interest Amount Amortization - <2/6> 0 180.20\n05/12/2026 12345678903 IGST-CI@18% 0 32.44\nInterest will be charged if your total amount due is not paid"))

    @Test fun sbiFeeAndItsReversal() = assertEquals(listOf("Card annual fee" to 499_00L, "GST on card charges" to 44_91L, "GST on card charges" to 44_91L, "Card annual fee" to -499_00L, "GST on card charges" to -44_91L, "GST on card charges" to -44_91L), of("SBI Card",
        "02 Jul 26 ANNUAL FEE CHARGED (EXCL TAX 89.82) 499.00 D\nCGST DB @ 9.00% 44.91 D\nSGST DB @ 9.00% 44.91 D\n20 Jul 26 Annual Fee (EXCL TAX 89.82) 499.00 C\nCGST CR @ 9.00% 44.91 C\nSGST CR @ 9.00% 44.91 C\nPetrol Surcharge Waiver( ` )# 0.00 0.00 0.00"))

    @Test fun undatedTaxFollowsItsFee() = assertEquals(LocalDate.of(2026, 7, 2), ChargeReader.read("02 Jul 26 ANNUAL FEE CHARGED 499.00 D\nCGST DB @ 9.00% 44.91 D", "SBI Card").last().day)

    @Test fun sliceSummary() {
        val t = { i: String, s: String -> "Credit card statement\nStatement summary\nSpends ₹9,000.00\nRefunds & repayments ₹0.00\nInterest ₹$i\nSurcharge ₹$s\nTotal amount due ₹9,000.00\nMin amount due ₹900.00\nInterest Cafe ₹300" }
        assertEquals(emptyList(), of("Slice", t("0.00", "0.00"))); assertEquals(listOf("Card interest" to 12_30L, "Card surcharge" to 5_00L), of("Slice", t("12.30", "5.00")))
    }

    @Test fun smallPrintIsNotACharge() = assertEquals(emptyList(), of("HDFC Bank",
        "Total Interest charged on 15th June 45.62 Late payment fee Rs 500\nlate payment fee Rs. 100.00 if the amount is below\nGST at 18.00 is charged on all fees"))
}
