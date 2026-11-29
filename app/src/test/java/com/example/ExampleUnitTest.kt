package com.example

import com.example.nfc.HexUtils
import com.example.nfc.MifareClassicEngine
import com.example.nfc.NdefCodec
import com.example.nfc.ParsedNdefRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun uidConverterComputesAllFormats() {
        val result = HexUtils.convertUid("04:A1:2B:3C")
        assertNotNull(result)
        assertEquals("04:A1:2B:3C", result!!.normalizedColonHex)
        assertEquals("3C:2B:A1:04", result.reversedColonHex)
        assertEquals(4, result.byteLength)
        assertEquals("0077671228", result.bigEndianDec)
        assertEquals("1009492228", result.littleEndianDec)
        assertNotNull(result.wiegand26)
        assertNotNull(result.wiegand34)
    }

    @Test
    fun currencyAndStatusWordFormatting() {
        assertEquals("¥ 42.50", HexUtils.formatCurrencyYuan(4250))
        assertEquals("¥ 0.05", HexUtils.formatCurrencyYuan(5))
        assertTrue(HexUtils.describeStatusWord("9000").contains("成功"))
        assertTrue(HexUtils.describeStatusWord("6A82").contains("未找到"))
    }

    @Test
    fun ndefRecordSerializationRoundTrip() {
        val records = listOf(
            ParsedNdefRecord("网址/URI", "https://example.com", "RTD_URI", 24, isUri = true),
            ParsedNdefRecord("文本 (Text)", "[zh] 测试标签", "RTD_TEXT", 18, isUri = false)
        )
        val encoded = NdefCodec.serializeRecords(records)
        val decoded = NdefCodec.deserializeRecords(encoded)
        assertEquals(records, decoded)
    }

    @Test
    fun mifareAccessBitsAndBlock0Validation() {
        // Factory default trailer FF078069 is valid
        val validTrailer = HexUtils.fromHex("FFFFFFFFFFFFFF078069FFFFFFFFFFFF")!!
        assertTrue(MifareClassicEngine.isValidAccessBits(validTrailer))

        // Corrupted access bits must be rejected to prevent bricking sectors
        val invalidTrailer = HexUtils.fromHex("FFFFFFFFFFFF00000069FFFFFFFFFFFF")!!
        assertFalse(MifareClassicEngine.isValidAccessBits(invalidTrailer))

        // 04 ^ A1 ^ 2B ^ 3C = B2
        val validBlock0 = HexUtils.fromHex("04A12B3CB20804006263646566676869")!!
        assertTrue(MifareClassicEngine.isValidBlock0(validBlock0))

        val badBccBlock0 = HexUtils.fromHex("04A12B3CFF0804006263646566676869")!!
        assertFalse(MifareClassicEngine.isValidBlock0(badBccBlock0))
    }

    @Test
    fun mifareMctParseAndBlockEditRoundTrip() {
        val mct = """
            +Sector: 0
            04A12B3CB20804006263646566676869
            00000000000000000000000000000000
            112233445566778899AABBCCDDEEFF00
            FFFFFFFFFFFFFF078069FFFFFFFFFFFF
        """.trimIndent()

        val parsed = MifareClassicEngine.parseMctText(mct)
        assertNotNull(parsed)
        assertEquals("04:A1:2B:3C", parsed!!.uid)
        assertEquals(1, parsed.sectorCount)
        assertEquals(4, parsed.blockCount)

        val editedMct = MifareClassicEngine.updateBlockInMctText(
            mctText = mct,
            targetSector = 0,
            targetBlockInSector = 1,
            newHex32 = "AABBCCDDEEFF00112233445566778899"
        )
        assertNotNull(editedMct)
        val reparsed = MifareClassicEngine.parseMctText(editedMct!!)
        assertEquals("AABBCCDDEEFF00112233445566778899", reparsed!!.sectors[0].blocks[1].hexData)
    }

    @Test
    fun safeExternalUriAndBareUrlValidation() {
        assertTrue(HexUtils.isSafeExternalUri("https://example.com/nfc"))
        assertTrue(HexUtils.isSafeExternalUri("http://example.com"))
        assertTrue(HexUtils.isSafeExternalUri("tel:13800138000"))
        assertTrue(HexUtils.isSafeExternalUri("mailto:user@example.com"))

        // Disallow unsafe or empty schemes
        assertFalse(HexUtils.isSafeExternalUri("file:///etc/passwd"))
        assertFalse(HexUtils.isSafeExternalUri("intent://scan/#Intent;end"))
        assertFalse(HexUtils.isSafeExternalUri("javascript:alert(1)"))
        assertFalse(HexUtils.isSafeExternalUri("https://"))
        assertFalse(HexUtils.isSafeExternalUri("tel:"))

        // Bare URL prefix should be rejected before NDEF creation
        assertEquals(null, NdefCodec.buildUrlMessage("https://"))
        assertEquals(null, NdefCodec.buildUrlMessage("http://"))
        assertEquals(null, NdefCodec.buildUrlMessage("tel:"))
        assertEquals(null, NdefCodec.buildUrlMessage("mailto:"))
    }

    @Test
    fun mifareSevenByteUidAndPartialUnknownTrailerParsing() {
        val sevenByteBlock0 = HexUtils.fromHex("04112233445566084400000000000000")!!
        assertTrue(MifareClassicEngine.isValidBlock0(sevenByteBlock0, uidByteLength = 7))

        val zeroSevenByteBlock0 = HexUtils.fromHex("00000000000000084400000000000000")!!
        assertFalse(MifareClassicEngine.isValidBlock0(zeroSevenByteBlock0, uidByteLength = 7))

        val partialTrailerMct = """
            +Sector: 1
            112233445566778899AABBCCDDEEFF00
            00000000000000000000000000000000
            00000000000000000000000000000000
            FFFFFFFFFFFFFF078069------------
        """.trimIndent()

        val parsed = MifareClassicEngine.parseMctText(partialTrailerMct)
        assertNotNull(parsed)
        val sector1 = parsed!!.sectors.first()
        assertEquals("FFFFFFFFFFFF", sector1.keyAHex)
        assertEquals(null, sector1.keyBHex)
        assertEquals("FFFFFFFFFFFFFF078069------------", sector1.blocks.last().hexData)
        assertEquals(1, MifareClassicEngine.countEffectiveKeys("FFFFFFFFFFFF\n# comment\nINVALID", false))
    }

    @Test
    fun unionPayPbocTlvMaskingAndLogParsing() {
        // 1. Full PAN formatting & optional masking helper
        assertEquals(
            "6228 4800 1234 5678",
            com.example.nfc.EmvCardParser.formatPan("6228480012345678")
        )
        assertEquals(
            "6217 0000 1234 5671 234",
            com.example.nfc.EmvCardParser.formatPan("6217000012345671234")
        )
        assertEquals(
            "6228 48** **** 5678",
            com.example.nfc.EmvCardParser.maskPan("6228480012345678")
        )
        assertEquals(
            "6217 00** **** ***1 234",
            com.example.nfc.EmvCardParser.maskPan("6217000012345671234")
        )

        // 2. PPSE BER-TLV extraction finds UnionPay AID A000000333010101
        val ppseSample = HexUtils.fromHex(
            "6F21840E325041592E5359532E4444463031A50FBF0C0C610A4F08A000000333010101"
        )!!
        val aids = com.example.nfc.EmvCardParser.extractUnionPayAidsFromPpse(ppseSample)
        assertEquals(listOf("A000000333010101"), aids)

        // 3. APDU sensitive TLV redaction masks 5A (PAN), 9F6B (Mastercard Track 2), and 56 (Track 1)
        val recordWithPan = HexUtils.fromHex("70105A0862284800123456785F2403291231")!!
        val redacted = com.example.nfc.BerTlvCodec.formatRedactedApduResponseHex(recordWithPan)
        assertFalse(redacted.contains("62 28 48"))
        assertTrue(redacted.contains("5A 08 ** ** ** ** ** ** ** **"))
        assertTrue(redacted.contains("5F 24 03 29 12 31"))

        val mcTrack2Record = HexUtils.fromHex("70139F6B0B5201081122339988D2912F5603414243")!!
        val redactedMc = com.example.nfc.BerTlvCodec.formatRedactedApduResponseHex(mcTrack2Record)
        assertFalse(redactedMc.contains("52 01 08"))
        assertFalse(redactedMc.contains("41 42 43"))
        assertTrue(redactedMc.contains("9F 6B 0B ** ** ** ** ** ** ** ** ** ** **"))
        assertTrue(redactedMc.contains("56 03 ** ** **"))

        // 4. PDOL GPO builder encodes requested TTQ(4B) + Country(2B)
        val pdol = HexUtils.fromHex("9F66049F1A02")!!
        val gpoHex = com.example.nfc.EmvCardParser.buildGpoCommandHex(pdol)
        assertTrue(gpoHex.startsWith("80A8000008830626000000015600"))

        // 5. Standard 45-byte PBOC chip log record decoding
        val merchantHex = HexUtils.toHex("UNIONPAY".toByteArray()) + "20".repeat(12)
        val logHex = "250815" + "143025" + "000000001550" + "000000000000" + "0156" + "0156" + merchantHex + "00" + "001A"
        val tx = com.example.nfc.EmvCardParser.parsePbocLogRecord(1, HexUtils.fromHex(logHex)!!, null)
        assertNotNull(tx)
        assertEquals(1550L, tx!!.amountCents)
        assertEquals("2025-08-15 14:30:25", tx.timestampText)
        assertTrue(tx.terminalId.contains("UNIONPAY"))
        assertTrue(tx.terminalId.contains("ATC#26"))
    }

    @Test
    fun mastercardChinaNetsUnionParsingAndEdgeCases() {
        // PPSE with Mastercard AID A0000000041010 (7 bytes)
        val mcPpse = HexUtils.fromHex(
            "6F20840E325041592E5359532E4444463031A50EBF0C0B61094F07A0000000041010"
        )!!
        val aids = com.example.nfc.EmvCardParser.extractSupportedEmvAidsFromPpse(mcPpse)
        assertEquals(listOf("A0000000041010"), aids)

        // PPSE with non-target AID (Amex A000000025010801): extractAllAidsFromPpse finds it, supported is empty
        val amexPpse = HexUtils.fromHex(
            "6F21840E325041592E5359532E4444463031A50FBF0C0C610A4F08A000000025010801"
        )!!
        assertEquals(listOf("A000000025010801"), com.example.nfc.EmvCardParser.extractAllAidsFromPpse(amexPpse))
        assertTrue(com.example.nfc.EmvCardParser.extractSupportedEmvAidsFromPpse(amexPpse).isEmpty())

        // Mastercard China (万事网联) card name resolution when 5F28/9F42 = 0156
        assertEquals(
            "万事网联 借记卡 (Mastercard CN)",
            com.example.nfc.EmvCardParser.resolveEmvCardName(
                aid = "A0000000041010",
                appLabel = "Mastercard Debit",
                isMastercardChina = true
            )
        )
        assertEquals(
            "万事网联 贷记卡 (Mastercard CN)",
            com.example.nfc.EmvCardParser.resolveEmvCardName(
                aid = "A0000000041010",
                appLabel = "Mastercard Credit",
                isMastercardChina = true
            )
        )

        // Empty-PDOL GPO command (typical for Mastercard M/Chip)
        assertEquals("80A8000002830000", com.example.nfc.EmvCardParser.buildGpoCommandHex(null))

        // Long PDOL (> 0x7F bytes) uses BER 0x81 length encoding instead of truncating length byte
        val longPdol = HexUtils.fromHex("9F028182")!! // asks for 130 bytes
        val longGpoHex = com.example.nfc.EmvCardParser.buildGpoCommandHex(longPdol)
        assertTrue(longGpoHex.startsWith("80A8000085838182"))

        // FCI metadata extraction picks up 5F28 (0156) & 9F42 (0156) directly
        val fciNodes = com.example.nfc.BerTlvCodec.parseBerTlv(
            HexUtils.fromHex("6F0CA50A5F280201569F42020156")!!
        )
        val fciInfo = com.example.nfc.EmvCardParser.extractCardInfoFromNodes(fciNodes)
        assertNotNull(fciInfo)
        assertEquals("0156", fciInfo!!.issuerCountryCode)
        assertEquals("0156", fciInfo.appCurrencyCode)

        // BerTlvNode value equality works on ByteArray content
        val n1 = com.example.nfc.BerTlvNode("5F28", byteArrayOf(0x01, 0x56))
        val n2 = com.example.nfc.BerTlvNode("5F28", byteArrayOf(0x01, 0x56))
        assertEquals(n1, n2)
        assertEquals(n1.hashCode(), n2.hashCode())

        // Mastercard 16-digit PAN masking
        assertEquals(
            "5201 08** **** 9988",
            com.example.nfc.EmvCardParser.maskPan("5201081122339988")
        )
    }

    @Test
    fun emvDisconnectAbortsRemainingApdusAndKeepsPartialData() {
        val ppseResp = HexUtils.fromHex(
            "6F20840E325041592E5359532E4444463031A50EBF0C0B61094F07A00000000410109000"
        )!!
        val fciResp = HexUtils.fromHex("6F0CA50A5F280201569F420201569000")!!
        val gpoResp = HexUtils.fromHex(
            "77105A0852010811223399885F24032912319000"
        )!!

        val logs = mutableListOf<com.example.nfc.ApduLogEntry>()
        var callCount = 0
        val result = com.example.nfc.EmvCardParser.tryReadEmvCard(ppseResp, logs) { _, _, _ ->
            callCount++
            when (callCount) {
                1 -> fciResp // SELECT AID succeeds with 5F28/9F42 = 0156
                2 -> gpoResp // GPO returns PAN + expiry
                else -> throw java.io.IOException("Tag was lost")
            }
        }

        assertNotNull(result)
        assertTrue(result!!.isEmvPaymentCard)
        assertEquals("万事网联 万事达卡 (Mastercard CN)", result.cardName)
        assertEquals("5201 0811 2233 9988", result.cardNumber)
        assertEquals("2029-12-31", result.expiryDate)
        // Should stop immediately on the 3rd call (first IOException) instead of issuing further APDUs
        assertEquals(3, callCount)
    }

    @Test
    fun visaPayWaveEmvParsingAndTransitCollisionGuard() {
        // 1. PPSE extracts Visa AID A0000000031010 as supported EMV card
        val visaPpse = HexUtils.fromHex(
            "6F20840E325041592E5359532E4444463031A50EBF0C0B61094F07A0000000031010"
        )!!
        assertEquals(listOf("A0000000031010"), com.example.nfc.EmvCardParser.extractSupportedEmvAidsFromPpse(visaPpse))
        assertTrue(com.example.nfc.EmvCardParser.isVisaAid("A0000000031010"))

        // 2. China legacy PBOC transit AID A00000000386980701 must NOT be misclassified as Visa
        assertFalse(com.example.nfc.EmvCardParser.isVisaAid("A00000000386980701"))

        // 3. Visa card name resolution
        assertEquals("Visa 借记卡", com.example.nfc.EmvCardParser.resolveEmvCardName("A0000000031010", "VISA DEBIT"))
        assertEquals("Visa 信用卡", com.example.nfc.EmvCardParser.resolveEmvCardName("A0000000031010", "VISA CREDIT"))
        assertEquals(
            "Visa 芯片卡 (Visa) · VISA INFINITE",
            com.example.nfc.EmvCardParser.resolveEmvCardName("A0000000031010", "VISA INFINITE")
        )
        assertEquals("Visa Electron", com.example.nfc.EmvCardParser.resolveEmvCardName("A0000000032010", null))

        // 4. End-to-end Visa qVSDC read with GPO 6985 fallback retry + Track 2 (57) directly in GPO 77 response
        val visaPpseWithSw = HexUtils.fromHex(
            "6F20840E325041592E5359532E4444463031A50EBF0C0B61094F07A00000000310109000"
        )!!
        // FCI: 50 = "VISA CREDIT" (11B), 9F38 = 9F66 04 (3B), 5F28 = 0840 (US)
        // 50 0B 5649534120435245444954 (13B) + 9F38 03 9F6604 (6B) + 5F28 02 0840 (5B) = 24B (0x18)
        // A5 18 <24B> (26B = 0x1A) -> 6F 1A <26B>
        val visaFci = HexUtils.fromHex(
            "6F1AA518500B56495341204352454449549F38039F66045F280208409000"
        )!!
        val sw6985 = HexUtils.fromHex("6985")!!
        // GPO 77 with Tag 57 (Track 2): 4111112222334444 D 2810 2010000000F (16 bytes = 0x10)
        // 57 10 <16B> (18B = 0x12) -> 77 12 <18B>
        val visaGpoOk = HexUtils.fromHex(
            "771257104111112222334444D28102010000000F9000"
        )!!

        val logs = mutableListOf<com.example.nfc.ApduLogEntry>()
        val cmds = mutableListOf<String>()
        val result = com.example.nfc.EmvCardParser.tryReadEmvCard(visaPpseWithSw, logs) { _, cmd, _ ->
            cmds.add(cmd)
            when {
                cmd.startsWith("00A4040007A0000000031010") -> visaFci
                cmd.startsWith("80A8000006830426000000") -> sw6985 // First GPO rejected
                cmd.startsWith("80A80000068304B620C000") -> visaGpoOk // Visa compatibility retry succeeds
                else -> HexUtils.fromHex("6A82")!!
            }
        }

        assertNotNull(result)
        assertTrue(result!!.isEmvPaymentCard)
        assertEquals("Visa 信用卡", result.cardName)
        assertEquals("4111 1122 2233 4444", result.cardNumber)
        assertEquals("2028-10", result.expiryDate)
        assertTrue(result.extraChipInfo!!.contains("美国 (0840)"))
        assertTrue(cmds.any { it.startsWith("80A80000068304B620C000") })
    }
}
