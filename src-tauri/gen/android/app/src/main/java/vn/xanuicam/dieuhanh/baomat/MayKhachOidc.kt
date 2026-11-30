package vn.xanuicam.dieuhanh.baomat

import java.net.URL
import javax.net.ssl.HttpsURLConnection

/**
 * Gọi HTTP tới máy chủ OIDC. ĐỒNG BỘ - chỉ gọi từ luồng nền ([PhienUngDung] lo việc đó).
 *
 * - Chỉ HTTPS tới đúng host `id.xanuicam.vn` (cấu hình mạng của app đã cấm cleartext và chỉ tin CA hệ thống - ADR-0006).
 * - Không cookie: `HttpURLConnection` của Android không có CookieHandler mặc định, và token native không bao giờ đi qua
 *   cookie (ADR 009). Không bộ nhớ đệm. Không theo chuyển hướng (một 30x ở token endpoint là cấu hình sai, không đi theo).
 * - Không ghi nhật ký thân yêu cầu/phản hồi: chúng chứa mã uỷ quyền và token.
 */
object MayKhachOidc {
  private const val HOST = "id.xanuicam.vn"
  private const val HET_GIO_MS = 15_000

  data class PhanHoi(val trangThai: Int, val than: String)

  fun postForm(url: String, than: Map<String, String>): PhanHoi = goi(url, "POST", Oidc.maHoaForm(than), null)

  fun getBearer(url: String, accessToken: String): PhanHoi = goi(url, "GET", null, accessToken)

  private fun goi(url: String, phuongThuc: String, thanForm: String?, bearer: String?): PhanHoi {
    val u = URL(url)
    require(u.protocol == "https" && u.host == HOST) { "Chỉ gọi máy chủ đăng nhập của xã qua HTTPS." }
    val c = u.openConnection() as HttpsURLConnection
    try {
      c.requestMethod = phuongThuc
      c.instanceFollowRedirects = false
      c.useCaches = false
      c.connectTimeout = HET_GIO_MS
      c.readTimeout = HET_GIO_MS
      c.setRequestProperty("Accept", "application/json")
      if (bearer != null) c.setRequestProperty("Authorization", "Bearer $bearer")
      if (thanForm != null) {
        val b = thanForm.toByteArray(Charsets.UTF_8)
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
        c.setFixedLengthStreamingMode(b.size)
        c.outputStream.use { it.write(b) }
      }
      val ma = c.responseCode
      val luong = if (ma in 200..299) c.inputStream else c.errorStream
      val than = luong?.use { docGioiHan(it) } ?: ""
      return PhanHoi(ma, than)
    } finally {
      c.disconnect()
    }
  }

  private fun docGioiHan(s: java.io.InputStream): String {
    val out = java.io.ByteArrayOutputStream()
    val dem = ByteArray(4096)
    while (out.size() < GIOI_HAN_THAN) {
      val n = s.read(dem, 0, minOf(dem.size, GIOI_HAN_THAN - out.size()))
      if (n < 0) break
      out.write(dem, 0, n)
    }
    return out.toString("UTF-8")
  }

  /** Phản hồi OIDC của ta chỉ vài KB; giới hạn để máy chủ giả/lỗi không làm tràn bộ nhớ. */
  private const val GIOI_HAN_THAN = 64 * 1024
}
