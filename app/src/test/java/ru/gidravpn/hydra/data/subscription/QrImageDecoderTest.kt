package ru.gidravpn.hydra.data.subscription

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.gidravpn.hydra.data.subscription.ImportDetector.Result

/** Кодирует настоящий QR (ZXing) и проверяет, что наш разбор его достаёт: обычный, инвертированный, уменьшенный. */
class QrImageDecoderTest {

    private fun render(text: String, size: Int, invert: Boolean = false): IntArray {
        val m: BitMatrix = QRCodeWriter().encode(
            text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 4),
        )
        return IntArray(size * size) { i ->
            val dark = m.get(i % size, i / size)
            if (dark != invert) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
    }

    private val link = "vless://b831381d-6324-4d53-ad4f-8cda48b30811@203.0.113.10:443?security=reality&sni=example.com#Test"

    @Test fun decodesNormalQr() {
        assertEquals(listOf(link), QrImageDecoder.decodePixels(400, 400, render(link, 400)))
    }

    @Test fun decodesInvertedQr() {
        assertEquals(listOf(link), QrImageDecoder.decodePixels(400, 400, render(link, 400, invert = true)))
    }

    @Test fun decodesLongSubscriptionUrl() {
        val url = "https://sub.example.com/sub/" + "a1b2c3d4".repeat(12) + "?flag=v2ray"
        assertEquals(listOf(url), QrImageDecoder.decodePixels(500, 500, render(url, 500)))
    }

    @Test fun blankImageHasNoCode() {
        assertTrue(QrImageDecoder.decodePixels(200, 200, IntArray(200 * 200) { 0xFFFFFFFF.toInt() }).isEmpty())
    }
}

/** 0.8.7: QR → умный импорт. Настоящий QR (ZXing) с теми же параметрами, что QrEncoder (UTF-8, уровень M), — и тот же
 *  разбор, что в «QR из фото», и та же классификация, что в UI (ImportDetector). Так проверяется, что зашифрованная
 *  ссылка подписки, сделанная в «Поделиться», открывается через любой путь импорта одинаково. */
class QrImportRoundTripTest {

    /** Как QrEncoder.encode: UTF-8 (ZXing по умолчанию пишет ISO-8859-1 — кириллица бы портилась), уровень M, поле 4. */
    private fun render(text: String, size: Int): IntArray {
        val m: BitMatrix = QRCodeWriter().encode(
            text, BarcodeFormat.QR_CODE, size, size, mapOf(
                EncodeHintType.MARGIN to 4,
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.CHARACTER_SET to "UTF-8",
            ),
        )
        return IntArray(size * size) { i -> if (m.get(i % size, i / size)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    }

    private val iv = ByteArray(12) { it.toByte() }
    private val subUrl = "https://sub.example.com/sub/abc123token"
    private val crypt = HydraCryptLink.encodeDeterministic(subUrl, "Моя подписка", iv)!!
    private val vless = "vless://b831381d-6324-4d53-ad4f-8cda48b30811@203.0.113.10:443?security=reality&sni=example.com#Test"

    /** Путь «QR из фото»: картинка → тексты → ImportDetector (то же, что MainViewModel.importFromImage). */
    private fun importFromImage(pixels: IntArray, size: Int): List<ImportDetector.Result> {
        val codes = QrImageDecoder.decodePixels(size, size, pixels)
        assertTrue("QR не распознан", codes.isNotEmpty())
        return codes.map { ImportDetector.classify(it) }
    }

    @Test fun encryptedSubscriptionQrImportsWithItsName() {
        val r = importFromImage(render(crypt, 600), 600).single() as Result.SubscriptionUrl
        assertEquals(subUrl, r.url)
        // Имя переживает шифрование и QR (кириллица — в UTF-8): получатель видит имя отправителя.
        assertEquals("Моя подписка", r.nameHint)
    }

    @Test fun plainHttpsQrIsSubscription() {
        val r = importFromImage(render("https://sub.example.com/sub/abc123token", 400), 400).single() as Result.SubscriptionUrl
        assertEquals("https://sub.example.com/sub/abc123token", r.url)
    }

    @Test fun vlessQrIsServer() {
        val r = importFromImage(render(vless, 400), 400).single() as Result.Servers
        assertEquals(1, r.profiles.size)
        assertEquals("203.0.113.10", r.profiles.single().address)
    }

    @Test fun routerLinkQrIsNotMisread() {
        // hydravpn-router:// — ссылка сопряжения роутера, а не подписка: умный импорт её честно не принимает
        // (роутер добавляется на вкладке «Роутеры»), но и не путает с подпиской.
        val router = "hydravpn-router://192.168.1.1:8088?token=abcdef0123456789&tls=1"
        val codes = QrImageDecoder.decodePixels(400, 400, render(router, 400))
        assertEquals(listOf(router), codes)
        assertTrue(ImportDetector.classify(codes.single()) is Result.Unsupported)
    }

    @Test fun trailingWhitespaceAndUppercaseSchemeSurviveQrAndImport() {
        // QR-ридеры и мессенджеры добавляют пробелы/перенос; схема могла быть набрана в верхнем регистре.
        for (text in listOf("  $crypt  \n", crypt.replace("hydra://crypt1/", "HYDRA://CRYPT1/"))) {
            val codes = QrImageDecoder.decodePixels(600, 600, render(text, 600))
            val r = ImportDetector.classify(codes.single()) as Result.SubscriptionUrl
            assertEquals(subUrl, r.url)
            assertEquals("Моя подписка", r.nameHint)
        }
    }
}
