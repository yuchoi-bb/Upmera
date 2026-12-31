package com.upmera.camera.scan

import android.app.SearchManager
import android.content.Intent
import android.net.Uri
import com.google.mlkit.vision.barcode.common.Barcode

/** A scanned code, described for display, with the most useful action for its type. */
data class BarcodeResult(
    val kind: String,
    val text: String,
    val raw: String,
    val format: String,
    val actionLabel: String?,
    val actionIntent: Intent?,
    /** Text the copy button copies (e.g. the Wi-Fi password). */
    val copyText: String,
) {
    companion object {
        fun from(barcode: Barcode): BarcodeResult {
            val raw = barcode.rawValue.orEmpty()
            val display = barcode.displayValue ?: raw
            val format = formatName(barcode.format)

            fun result(kind: String, text: String = display, label: String? = null, intent: Intent? = null, copy: String = raw) =
                BarcodeResult(kind, text, raw, format, label, intent, copy)

            return when (barcode.valueType) {
                Barcode.TYPE_URL -> {
                    val url = barcode.url?.url ?: raw
                    result("웹 주소", url, "열기", Intent(Intent.ACTION_VIEW, Uri.parse(url)), url)
                }
                Barcode.TYPE_PHONE -> {
                    val number = barcode.phone?.number ?: raw
                    result("전화번호", number, "전화 걸기", Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")), number)
                }
                Barcode.TYPE_SMS -> {
                    val number = barcode.sms?.phoneNumber.orEmpty()
                    val message = barcode.sms?.message.orEmpty()
                    result(
                        "문자 메시지", "$number\n$message".trim(), "문자 보내기",
                        Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$number")).putExtra("sms_body", message),
                    )
                }
                Barcode.TYPE_EMAIL -> {
                    val address = barcode.email?.address.orEmpty()
                    result(
                        "이메일", listOfNotNull(address, barcode.email?.subject, barcode.email?.body)
                            .filter { it.isNotBlank() }.joinToString("\n"),
                        "메일 쓰기",
                        Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$address"))
                            .putExtra(Intent.EXTRA_SUBJECT, barcode.email?.subject.orEmpty())
                            .putExtra(Intent.EXTRA_TEXT, barcode.email?.body.orEmpty()),
                        address,
                    )
                }
                Barcode.TYPE_WIFI -> {
                    val ssid = barcode.wifi?.ssid.orEmpty()
                    val password = barcode.wifi?.password.orEmpty()
                    result(
                        "Wi-Fi",
                        "네트워크: $ssid" + if (password.isNotEmpty()) "\n비밀번호: $password" else "",
                        "Wi-Fi 설정 열기",
                        Intent(android.provider.Settings.ACTION_WIFI_SETTINGS),
                        password.ifEmpty { ssid },
                    )
                }
                Barcode.TYPE_GEO -> {
                    val geo = barcode.geoPoint
                    val uri = if (geo != null) "geo:${geo.lat},${geo.lng}" else raw
                    result("위치", geo?.let { "${it.lat}, ${it.lng}" } ?: raw, "지도에서 보기", Intent(Intent.ACTION_VIEW, Uri.parse(uri)))
                }
                Barcode.TYPE_CONTACT_INFO -> {
                    val c = barcode.contactInfo
                    val text = listOfNotNull(
                        c?.name?.formattedName,
                        c?.organization,
                        c?.phones?.firstOrNull()?.number,
                        c?.emails?.firstOrNull()?.address,
                    ).filter { it.isNotBlank() }.joinToString("\n").ifEmpty { display }
                    result("연락처", text)
                }
                Barcode.TYPE_ISBN -> result("책 (ISBN)", display, "웹에서 검색", webSearch(raw))
                Barcode.TYPE_PRODUCT -> result("상품 바코드", display, "웹에서 검색", webSearch(raw))
                else -> {
                    if (raw.startsWith("http://") || raw.startsWith("https://")) {
                        result("웹 주소", raw, "열기", Intent(Intent.ACTION_VIEW, Uri.parse(raw)))
                    } else {
                        result("텍스트", display, "웹에서 검색", webSearch(raw))
                    }
                }
            }
        }

        private fun webSearch(query: String) =
            Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, query)

        private fun formatName(format: Int) = when (format) {
            Barcode.FORMAT_QR_CODE -> "QR 코드"
            Barcode.FORMAT_EAN_13 -> "EAN-13"
            Barcode.FORMAT_EAN_8 -> "EAN-8"
            Barcode.FORMAT_UPC_A -> "UPC-A"
            Barcode.FORMAT_UPC_E -> "UPC-E"
            Barcode.FORMAT_CODE_128 -> "Code 128"
            Barcode.FORMAT_CODE_39 -> "Code 39"
            Barcode.FORMAT_CODE_93 -> "Code 93"
            Barcode.FORMAT_CODABAR -> "Codabar"
            Barcode.FORMAT_ITF -> "ITF"
            Barcode.FORMAT_DATA_MATRIX -> "Data Matrix"
            Barcode.FORMAT_PDF417 -> "PDF417"
            Barcode.FORMAT_AZTEC -> "Aztec"
            else -> "바코드"
        }
    }
}
