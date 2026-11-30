package vn.xanuicam.dieuhanh.baomat

import android.app.Application
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import java.util.concurrent.Executors

/**
 * Trạng thái bảo mật của app (ADR-0007): khoá màn hình riêng + phiên OIDC native.
 *
 * Bất biến:
 * 1. App KHỞI ĐỘNG ở trạng thái KHOÁ, và quay lại KHOÁ khi đã ở nền ≥ [AN_TOI_DA_MS]. Khoá = xoá access/refresh token
 *    khỏi bộ nhớ; muốn có lại phải qua BiometricPrompt (refresh token chỉ giải mã được bằng sinh trắc lớp mạnh).
 * 2. Access token chỉ ở bộ nhớ, không bao giờ xuống đĩa, không bao giờ vào WebView.
 * 3. Refresh token XOAY mỗi lần làm mới; bản mới LUÔN được cất ngay (khoá công khai, không cần sinh trắc) - kể cả khi app
 *    vừa bị khoá giữa lúc đang làm mới. Bỏ bản mới đi thì bản cũ trên đĩa thành "token dùng lại" ⇒ máy chủ huỷ cả phiên.
 *
 * Mọi hàm public gọi trên luồng chính; mạng chạy ở [nen], kết quả quay về luồng chính.
 */
object PhienUngDung : DefaultLifecycleObserver {
  /** Ở nền quá 60 giây ⇒ khoá. Đủ cho chọn tệp/chụp ảnh từ WebView mà không bị hỏi vân tay mỗi lần. */
  const val AN_TOI_DA_MS = 60_000L

  private val nen = Executors.newSingleThreadExecutor()
  private val chinh = Handler(Looper.getMainLooper())
  private lateinit var kho: KhoToken
  private var daKhoiTao = false

  var dangKhoa = true
    private set
  private var roiNenLuc = 0L
  /** Đang ở Custom Tab đăng nhập: không khoá vì "ở nền" tới mốc này (người dùng đang xác thực ở `id.`). */
  private var mienKhoaDen = 0L

  private var luot: Oidc.LuotDangNhap? = null
  private var refreshToken: String? = null
  private var accessToken: String? = null
  private var accessHetHan = 0L
  /** Tăng mỗi lần đăng xuất - kết quả mạng của thế hệ cũ bị bỏ (không hồi sinh phiên đã đăng xuất). */
  private var theHe = 0
  private var dangLamMoi = false
  private val choToken = mutableListOf<(Result<String>) -> Unit>()

  fun khoiTao(app: Application) {
    if (daKhoiTao) return
    daKhoiTao = true
    kho = KhoToken(app)
    ProcessLifecycleOwner.get().lifecycle.addObserver(this)
  }

  override fun onStop(owner: LifecycleOwner) {
    roiNenLuc = SystemClock.elapsedRealtime()
  }

  override fun onStart(owner: LifecycleOwner) {
    val bayGio = SystemClock.elapsedRealtime()
    if (!dangKhoa && roiNenLuc > 0 && bayGio - roiNenLuc >= AN_TOI_DA_MS && bayGio > mienKhoaDen) khoa()
  }

  fun khoa() {
    dangKhoa = true
    accessToken = null
    refreshToken = null
    accessHetHan = 0L
  }

  // ---- Mở khoá (KhoaActivity) ----

  fun coTokenDaCat(): Boolean = kho.coToken()

  fun cipherMoToken() = kho.cipherGiaiMa()

  /** [cipherDaMo] = cipher BiometricPrompt vừa mở (null nếu mở bằng mã khoá máy - phiên ứng dụng vẫn đóng). */
  fun moKhoa(cipherDaMo: javax.crypto.Cipher?) {
    if (cipherDaMo != null) refreshToken = kho.doc(cipherDaMo)
    dangKhoa = false
  }

  // ---- Trạng thái cho màn Bảo mật ----

  enum class TinhTrang { CHUA_DANG_NHAP, DANG_NHAP, DA_CAT_CHUA_MO }

  fun tinhTrang(): TinhTrang = when {
    refreshToken != null -> TinhTrang.DANG_NHAP
    kho.coToken() -> TinhTrang.DA_CAT_CHUA_MO
    else -> TinhTrang.CHUA_DANG_NHAP
  }

  // ---- Đăng nhập (Custom Tab) ----

  fun batDauDangNhap(): String {
    val l = Oidc.taoLuot(SystemClock.elapsedRealtime())
    luot = l
    mienKhoaDen = SystemClock.elapsedRealtime() + Oidc.HAN_LUOT_MS
    return Oidc.urlUyQuyen(l)
  }

  /** Kết quả: thông điệp cho người dùng. `daCatTrenMay=false` ⇒ máy không có sinh trắc mạnh, phiên chỉ sống tới lần khoá. */
  data class KetQuaDangNhap(val daCatTrenMay: Boolean)

  fun xuLyCallback(uri: Uri, xong: (Result<KetQuaDangNhap>) -> Unit) {
    val l = luot
    // Lượt dùng MỘT lần: callback thứ hai (kể cả giả) không bao giờ gặp lại verifier.
    luot = null
    mienKhoaDen = 0L
    if (uri.scheme != "vn.xanuicam.dieuhanh") return xong(Result.failure(Oidc.LoiOAuth("invalid_request", "Địa chỉ trả về không hợp lệ.")))
    val ts = uri.queryParameterNames.associateWith { uri.getQueryParameter(it) ?: "" }
    when (val kq = Oidc.docCallback(uri.path, ts, l, SystemClock.elapsedRealtime())) {
      is Oidc.KetQuaCallback.Loi -> xong(Result.failure(Oidc.LoiOAuth("callback", kq.lyDo)))
      is Oidc.KetQuaCallback.Ma -> {
        val the = theHe
        nen.execute {
          val r = runCatching {
            val ph = MayKhachOidc.postForm(Oidc.TOKEN, Oidc.thanDoiMa(kq.code, l!!))
            val bo = Oidc.docPhanHoiToken(ph.trangThai, ph.than, SystemClock.elapsedRealtime())
            Oidc.kiemIdToken(bo.idToken ?: throw Oidc.LoiOAuth("invalid_id_token", "Thiếu id_token."), l.nonce, System.currentTimeMillis() / 1000)
            // Cất ở luồng nền: lần đầu phải sinh cặp RSA trong Keystore/StrongBox - có máy mất vài giây.
            bo to kho.ghi(bo.refreshToken)
          }
          chinh.post {
            r.fold(
              onSuccess = { (bo, daCat) ->
                if (the != theHe) {
                  kho.xoa()
                  return@fold xong(Result.failure(Oidc.LoiOAuth("cancelled", "Đã huỷ.")))
                }
                refreshToken = bo.refreshToken
                accessToken = bo.accessToken
                accessHetHan = bo.hetHanLuc
                xong(Result.success(KetQuaDangNhap(daCat)))
              },
              onFailure = { xong(Result.failure(it)) },
            )
          }
        }
      }
    }
  }

  // ---- Dùng token (bộ quét QR ở pha sau gọi hàm này) ----

  /** Access token còn hạn; hết hạn thì làm mới bằng refresh token (single-flight). Lỗi ⇒ cần mở khoá/đăng nhập lại. */
  fun layAccessToken(xong: (Result<String>) -> Unit) {
    val at = accessToken
    if (at != null && SystemClock.elapsedRealtime() < accessHetHan) return xong(Result.success(at))
    val rt = refreshToken ?: return xong(Result.failure(Oidc.LoiOAuth("login_required", "Chưa đăng nhập ứng dụng hoặc ứng dụng đang khoá.")))
    choToken += xong
    if (dangLamMoi) return
    dangLamMoi = true
    val the = theHe
    nen.execute {
      val r = runCatching {
        val ph = MayKhachOidc.postForm(Oidc.TOKEN, Oidc.thanLamMoi(rt))
        val bo = Oidc.docPhanHoiToken(ph.trangThai, ph.than, SystemClock.elapsedRealtime())
        // Cất bản mới NGAY tại đây, trước mọi kiểm tra trạng thái - xem bất biến 3. Đăng xuất chen giữa thì luồng chính
        // xoá lại bên dưới.
        kho.ghi(bo.refreshToken)
        bo
      }
      chinh.post {
        dangLamMoi = false
        val ds = choToken.toList()
        choToken.clear()
        r.fold(
          onSuccess = { bo ->
            if (the != theHe) {
              kho.xoa()
              ds.forEach { it(Result.failure(Oidc.LoiOAuth("login_required", "Đã đăng xuất."))) }
              return@fold
            }
            if (dangKhoa) {
              ds.forEach { it(Result.failure(Oidc.LoiOAuth("login_required", "Ứng dụng đang khoá."))) }
              return@fold
            }
            refreshToken = bo.refreshToken
            accessToken = bo.accessToken
            accessHetHan = bo.hetHanLuc
            ds.forEach { it(Result.success(bo.accessToken)) }
          },
          onFailure = { e ->
            if (e is Oidc.LoiOAuth && e.ma == "invalid_grant" && the == theHe) dangXuatCucBo()
            ds.forEach { it(Result.failure(e)) }
          },
        )
      }
    }
  }

  /** Tên hiển thị từ `/userinfo` - màn Bảo mật dùng để chứng minh phiên ứng dụng chạy thật. */
  fun layTen(xong: (Result<String>) -> Unit) {
    layAccessToken { r ->
      r.fold(
        onSuccess = { at ->
          nen.execute {
            val kq = runCatching {
              val ph = MayKhachOidc.getBearer(Oidc.USERINFO, at)
              if (ph.trangThai != 200) throw Oidc.LoiOAuth("http_${ph.trangThai}", "Máy chủ từ chối phiên ứng dụng.")
              org.json.JSONObject(ph.than).optString("name")
            }
            chinh.post { xong(kq) }
          }
        },
        onFailure = { xong(Result.failure(it)) },
      )
    }
  }

  // ---- Đăng xuất ----

  /** Xoá phiên trên máy NGAY, rồi thu hồi phía máy chủ (RFC 7009, cố gắng hết sức - mất mạng thì phiên tự hết ≤ 12 giờ). */
  fun dangXuat() {
    val rt = refreshToken
    dangXuatCucBo()
    if (rt != null) nen.execute { runCatching { MayKhachOidc.postForm(Oidc.REVOKE, Oidc.thanThuHoi(rt)) } }
  }

  private fun dangXuatCucBo() {
    theHe += 1
    refreshToken = null
    accessToken = null
    accessHetHan = 0L
    kho.xoa()
  }
}
