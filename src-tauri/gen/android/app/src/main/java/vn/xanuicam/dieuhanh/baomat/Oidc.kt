package vn.xanuicam.dieuhanh.baomat

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Logic OIDC thuần (không đụng Android) cho client công khai `ubnd-app-android` - ADR-0007, ADR 009 của repo chính.
 *
 * Tách khỏi Activity/Keystore để kiểm bằng unit test JVM: mọi quyết định "chấp nhận hay từ chối" của luồng đăng nhập
 * nằm ở đây, phần Android chỉ chuyển dữ liệu.
 */
object Oidc {
  /** Issuer có đường dẫn (ADR 009 mục "Sửa đổi 27/11/2026"): khám phá ở `<issuer>/.well-known/openid-configuration`. */
  const val ISSUER = "https://id.xanuicam.vn/api/oidc"
  const val AUTHORIZE = "https://id.xanuicam.vn/authorize"
  const val TOKEN = "$ISSUER/token"
  const val REVOKE = "$ISSUER/revoke"
  const val USERINFO = "$ISSUER/userinfo"
  const val CLIENT_ID = "ubnd-app-android"
  /** Scheme riêng (RFC 8252 mục 7.1) - khớp TUYỆT ĐỐI với `redirectUris` đăng ký tĩnh ở máy chủ. */
  const val REDIRECT_URI = "vn.xanuicam.dieuhanh:/callback"
  const val SCOPE = "openid profile offline_access"

  /** Lệch đồng hồ chấp nhận được giữa điện thoại và máy chủ khi kiểm `exp`/`iat` của id_token. */
  private const val LECH_DONG_HO_GIAY = 120L

  private val ngauNhien = SecureRandom()

  /** Chuỗi ngẫu nhiên base64url không đệm từ [soByte] byte (32 byte ⇒ 43 ký tự, đủ cho code_verifier RFC 7636 mục 4.1). */
  fun chuoiNgauNhien(soByte: Int = 32): String {
    val b = ByteArray(soByte)
    ngauNhien.nextBytes(b)
    return Base64Url.ma(b)
  }

  /** code_challenge = BASE64URL(SHA256(ASCII(code_verifier))) - chỉ S256, máy chủ từ chối `plain`. */
  fun challengeS256(verifier: String): String =
    Base64Url.ma(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

  /** Một lượt đăng nhập đang chờ callback. Chỉ sống trong bộ nhớ - không ghi verifier xuống đĩa. */
  data class LuotDangNhap(val verifier: String, val state: String, val nonce: String, val taoLuc: Long)

  fun taoLuot(bayGio: Long): LuotDangNhap =
    LuotDangNhap(verifier = chuoiNgauNhien(), state = chuoiNgauNhien(), nonce = chuoiNgauNhien(), taoLuc = bayGio)

  fun urlUyQuyen(l: LuotDangNhap): String {
    val ts = linkedMapOf(
      "client_id" to CLIENT_ID,
      "redirect_uri" to REDIRECT_URI,
      "response_type" to "code",
      "scope" to SCOPE,
      "state" to l.state,
      "nonce" to l.nonce,
      "code_challenge" to challengeS256(l.verifier),
      "code_challenge_method" to "S256",
    )
    return AUTHORIZE + "?" + maHoaForm(ts)
  }

  fun maHoaForm(ts: Map<String, String>): String =
    ts.entries.joinToString("&") { (k, v) -> "${ma(k)}=${ma(v)}" }

  private fun ma(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

  /** Kết quả đọc callback `vn.xanuicam.dieuhanh:/callback?...`. */
  sealed class KetQuaCallback {
    data class Ma(val code: String) : KetQuaCallback()
    data class Loi(val lyDo: String) : KetQuaCallback()
  }

  /**
   * Kiểm callback. [duongDan] là phần path của URI, [thamSo] là query đã giải mã (mỗi khoá lấy giá trị đầu tiên).
   * Thứ tự kiểm có chủ đích: state TRƯỚC mọi thứ - callback không mang đúng state của lượt đang chờ là callback giả
   * (app khác gửi intent tới scheme của ta), không được làm gì kể cả hiển thị `error_description` của nó.
   */
  fun docCallback(duongDan: String?, thamSo: Map<String, String>, luot: LuotDangNhap?, bayGio: Long): KetQuaCallback {
    if (duongDan != "/callback") return KetQuaCallback.Loi("Địa chỉ trả về không hợp lệ.")
    if (luot == null) return KetQuaCallback.Loi("Không có lượt đăng nhập nào đang chờ. Vui lòng đăng nhập lại.")
    if (bayGio - luot.taoLuc > HAN_LUOT_MS) return KetQuaCallback.Loi("Lượt đăng nhập đã quá hạn. Vui lòng đăng nhập lại.")
    val state = thamSo["state"] ?: return KetQuaCallback.Loi("Phản hồi đăng nhập thiếu state.")
    if (!bangNhau(state, luot.state)) return KetQuaCallback.Loi("Phản hồi đăng nhập không khớp lượt đang chờ.")
    val loi = thamSo["error"]
    if (loi != null) {
      return KetQuaCallback.Loi(if (loi == "access_denied") "Bạn đã từ chối cho phép ứng dụng." else "Đăng nhập không thành công ($loi).")
    }
    // RFC 9207: máy chủ gắn `iss` vào phản hồi uỷ quyền - chặn tấn công trộn nhà cung cấp. Thiếu cũng từ chối: máy chủ
    // của ta LUÔN gửi, vắng nghĩa là phản hồi không đến từ nó.
    if (thamSo["iss"] != ISSUER) return KetQuaCallback.Loi("Phản hồi đăng nhập không đến từ máy chủ đăng nhập của xã.")
    val code = thamSo["code"]
    if (code.isNullOrEmpty() || code.length > 512) return KetQuaCallback.Loi("Phản hồi đăng nhập thiếu mã uỷ quyền.")
    return KetQuaCallback.Ma(code)
  }

  /** Lượt đăng nhập (Custom Tab mở tới lúc callback) sống tối đa 10 phút - đủ cho đăng nhập + MFA, không để treo. */
  const val HAN_LUOT_MS = 10 * 60 * 1000L

  /** Thân form đổi mã. */
  fun thanDoiMa(code: String, luot: LuotDangNhap): Map<String, String> = linkedMapOf(
    "grant_type" to "authorization_code",
    "code" to code,
    "redirect_uri" to REDIRECT_URI,
    "client_id" to CLIENT_ID,
    "code_verifier" to luot.verifier,
  )

  fun thanLamMoi(refreshToken: String): Map<String, String> = linkedMapOf(
    "grant_type" to "refresh_token",
    "refresh_token" to refreshToken,
    "client_id" to CLIENT_ID,
  )

  fun thanThuHoi(refreshToken: String): Map<String, String> = linkedMapOf(
    "token" to refreshToken,
    "token_type_hint" to "refresh_token",
    "client_id" to CLIENT_ID,
  )

  data class BoToken(val accessToken: String, val hetHanLuc: Long, val refreshToken: String, val idToken: String?)

  /** Lỗi theo RFC 6749 mục 5.2. `invalid_grant` ⇒ phiên ứng dụng đã chết, phải đăng nhập lại. */
  class LoiOAuth(val ma: String, moTa: String) : Exception(moTa)

  /** Đọc phản hồi token. Thiếu `refresh_token` cũng là lỗi: app không giữ được phiên qua lần khoá kế tiếp. */
  fun docPhanHoiToken(trangThai: Int, than: String, bayGio: Long): BoToken {
    val j = try { JSONObject(than) } catch (e: Exception) { throw LoiOAuth("invalid_response", "Máy chủ trả dữ liệu không đọc được.") }
    if (trangThai !in 200..299 || j.has("error")) {
      throw LoiOAuth(j.optString("error", "http_$trangThai"), j.optString("error_description", "Máy chủ từ chối yêu cầu."))
    }
    if (!j.optString("token_type").equals("Bearer", ignoreCase = true)) throw LoiOAuth("invalid_response", "Kiểu token không hỗ trợ.")
    val at = j.optString("access_token")
    val rt = j.optString("refresh_token")
    if (at.isEmpty() || rt.isEmpty()) throw LoiOAuth("invalid_response", "Phản hồi token thiếu trường bắt buộc.")
    val giay = j.optLong("expires_in", 0L).coerceIn(0L, 3600L)
    // Trừ 30 giây: làm mới TRƯỚC khi hết hạn thật, không để một lượt gọi API rơi đúng ranh giới.
    val hetHan = bayGio + (giay - 30L).coerceAtLeast(0L) * 1000L
    return BoToken(at, hetHan, rt, j.optString("id_token").ifEmpty { null })
  }

  /**
   * Kiểm claim của id_token nhận TRỰC TIẾP từ token endpoint qua TLS. Không kiểm chữ ký: OIDC Core 1.0 mục 3.1.3.7
   * điểm 6 cho phép dùng xác thực máy chủ TLS thay cho kiểm chữ ký trong luồng mã (client không nhận id_token qua trình
   * duyệt). Vẫn kiểm iss/aud/nonce/exp - nonce là thứ ràng id_token với ĐÚNG lượt đăng nhập này.
   */
  fun kiemIdToken(idToken: String, nonceMongDoi: String, bayGioGiay: Long): JSONObject {
    val phan = idToken.split('.')
    if (phan.size != 3) throw LoiOAuth("invalid_id_token", "id_token sai định dạng.")
    val claim = try {
      JSONObject(String(Base64Url.giai(phan[1]), Charsets.UTF_8))
    } catch (e: Exception) {
      throw LoiOAuth("invalid_id_token", "id_token không đọc được.")
    }
    if (claim.optString("iss") != ISSUER) throw LoiOAuth("invalid_id_token", "id_token sai nhà phát hành.")
    val aud = claim.opt("aud")
    val dungAud = when (aud) {
      is String -> aud == CLIENT_ID
      is JSONArray -> (0 until aud.length()).any { aud.optString(it) == CLIENT_ID } && (aud.length() == 1 || claim.optString("azp") == CLIENT_ID)
      else -> false
    }
    if (!dungAud) throw LoiOAuth("invalid_id_token", "id_token không dành cho ứng dụng này.")
    if (!bangNhau(claim.optString("nonce"), nonceMongDoi)) throw LoiOAuth("invalid_id_token", "id_token không khớp lượt đăng nhập.")
    val exp = claim.optLong("exp", 0L)
    if (exp + LECH_DONG_HO_GIAY < bayGioGiay) throw LoiOAuth("invalid_id_token", "id_token đã hết hạn - kiểm tra giờ của điện thoại.")
    val iat = claim.optLong("iat", 0L)
    if (iat - LECH_DONG_HO_GIAY > bayGioGiay) throw LoiOAuth("invalid_id_token", "id_token phát hành ở tương lai - kiểm tra giờ của điện thoại.")
    if (claim.optString("sub").isEmpty()) throw LoiOAuth("invalid_id_token", "id_token thiếu sub.")
    return claim
  }

  /** So sánh thời gian hằng - state/nonce là bí mật một lần, đừng để lộ độ dài tiền tố khớp qua thời gian chạy. */
  fun bangNhau(a: String, b: String): Boolean =
    MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))
}

/** Base64url không đệm (RFC 4648 mục 5). Tự viết vì `java.util.Base64` cần API 26 mà minSdk là 24. */
object Base64Url {
  private const val BANG = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

  fun ma(b: ByteArray): String {
    val sb = StringBuilder((b.size * 4 + 2) / 3)
    var i = 0
    while (i + 2 < b.size) {
      val n = (b[i].toInt() and 0xff shl 16) or (b[i + 1].toInt() and 0xff shl 8) or (b[i + 2].toInt() and 0xff)
      sb.append(BANG[n shr 18 and 63]).append(BANG[n shr 12 and 63]).append(BANG[n shr 6 and 63]).append(BANG[n and 63])
      i += 3
    }
    val con = b.size - i
    if (con == 1) {
      val n = b[i].toInt() and 0xff shl 16
      sb.append(BANG[n shr 18 and 63]).append(BANG[n shr 12 and 63])
    } else if (con == 2) {
      val n = (b[i].toInt() and 0xff shl 16) or (b[i + 1].toInt() and 0xff shl 8)
      sb.append(BANG[n shr 18 and 63]).append(BANG[n shr 12 and 63]).append(BANG[n shr 6 and 63])
    }
    return sb.toString()
  }

  fun giai(s: String): ByteArray {
    val sach = s.trimEnd('=')
    require(sach.length % 4 != 1) { "base64url sai độ dài" }
    val out = java.io.ByteArrayOutputStream(sach.length * 3 / 4)
    var dem = 0
    var tich = 0
    for (c in sach) {
      val v = BANG.indexOf(c)
      require(v >= 0) { "ký tự base64url không hợp lệ" }
      tich = (tich shl 6) or v
      dem += 6
      if (dem >= 8) {
        dem -= 8
        out.write(tich shr dem and 0xff)
      }
    }
    return out.toByteArray()
  }
}
