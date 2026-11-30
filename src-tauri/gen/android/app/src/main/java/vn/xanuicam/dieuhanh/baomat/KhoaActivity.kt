package vn.xanuicam.dieuhanh.baomat

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat

/**
 * Màn khoá phủ toàn app (ADR-0007). Mở bằng:
 * - Có refresh token đã cất: BiometricPrompt lớp MẠNH với CryptoObject - một lần chạm vừa mở app vừa giải mã phiên ứng dụng.
 *   Nút phụ "Dùng mã khoá máy" mở app bằng PIN/mật khẩu máy nhưng phiên ứng dụng vẫn đóng (PIN không mở được khoá Keystore).
 * - Chưa có token: sinh trắc HOẶC mã khoá máy (cổng giao diện, không giải mã gì).
 * - Máy KHÔNG đặt khoá màn hình: không mở - app chứa dữ liệu công dân, mất máy không khoá là lộ hết (chỉ dẫn vào Cài đặt).
 *
 * Nút Back không đóng màn khoá: đưa app xuống nền. Gọi [canMo] từ `onResume` của mọi Activity có nội dung.
 */
class KhoaActivity : AppCompatActivity() {
  private lateinit var thongBao: TextView
  private lateinit var nut: Button
  /** Đang có hộp BiometricPrompt mở - đừng mở hộp thứ hai (giữ qua xoay màn hình bằng savedInstanceState). */
  private var dangHoi = false
  /** Tự mở hộp xác thực khi màn khoá hiện lại. Tắt sau khi người dùng huỷ - để họ bấm "Thử lại", không bị hỏi dồn. */
  private var tuDongHoi = true

  override fun onCreate(savedInstanceState: Bundle?) {
    baoVeCuaSo(this)
    super.onCreate(savedInstanceState)
    val pad = (24 * resources.displayMetrics.density).toInt()
    thongBao = TextView(this).apply { textSize = 16f; gravity = Gravity.CENTER }
    nut = Button(this)
    setContentView(LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      gravity = Gravity.CENTER
      setPadding(pad, pad, pad, pad)
      addView(TextView(context).apply { text = "UBND Núi Cấm"; textSize = 22f; gravity = Gravity.CENTER })
      addView(thongBao, LinearLayout.LayoutParams(-1, -2).apply { topMargin = pad })
      addView(nut, LinearLayout.LayoutParams(-2, -2).apply { topMargin = pad; gravity = Gravity.CENTER_HORIZONTAL })
    })
    onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
      override fun handleOnBackPressed() { moveTaskToBack(true) }
    })
    dangHoi = savedInstanceState?.getBoolean("dangHoi") ?: false
  }

  override fun onResume() {
    super.onResume()
    // Mở lần đầu, hoặc quay về từ Cài đặt sau khi người dùng vừa đặt khoá màn hình: hỏi (lại).
    if (!PhienUngDung.dangKhoa) finish() else if (!dangHoi && tuDongHoi) hoi()
  }

  override fun onSaveInstanceState(outState: Bundle) {
    super.onSaveInstanceState(outState)
    outState.putBoolean("dangHoi", dangHoi)
  }

  private fun congGiaoDien(): Int =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) BIOMETRIC_STRONG or DEVICE_CREDENTIAL
    // Trước Android 11, androidx.biometric không hỗ trợ STRONG|DEVICE_CREDENTIAL; cổng GIAO DIỆN nhận WEAK|PIN.
    // Refresh token vẫn chỉ mở bằng STRONG (CryptoObject) ở mọi phiên bản.
    else BIOMETRIC_WEAK or DEVICE_CREDENTIAL

  private fun hoi() {
    val bm = BiometricManager.from(this)
    if (bm.canAuthenticate(congGiaoDien()) != BiometricManager.BIOMETRIC_SUCCESS) {
      hienLoi("Điện thoại chưa đặt khoá màn hình. Ứng dụng chứa dữ liệu công dân nên chỉ chạy trên máy đã đặt mã PIN, " +
        "mật khẩu, vân tay hoặc khuôn mặt.", "Mở Cài đặt bảo mật", tuDongHoiLai = true) {
        startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
      }
      return
    }
    val cipher = if (PhienUngDung.coTokenDaCat() && bm.canAuthenticate(BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS) {
      PhienUngDung.cipherMoToken()
    } else null
    if (cipher != null) hoiSinhTrac(cipher) else hoiCong()
  }

  private fun hoiSinhTrac(cipher: javax.crypto.Cipher) {
    dangHoi = true
    val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
      override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
        mo(result.cryptoObject?.cipher)
      }
      override fun onAuthenticationError(ma: Int, chuoi: CharSequence) {
        if (ma == BiometricPrompt.ERROR_NEGATIVE_BUTTON) hoiCong()
        else hienLoi("$chuoi", "Thử lại") { hoi() }
      }
    })
    prompt.authenticate(
      BiometricPrompt.PromptInfo.Builder()
        .setTitle("Mở khoá ứng dụng")
        .setSubtitle("Xác thực để mở ứng dụng và phiên đăng nhập")
        .setAllowedAuthenticators(BIOMETRIC_STRONG)
        .setNegativeButtonText("Dùng mã khoá máy")
        .setConfirmationRequired(false)
        .build(),
      BiometricPrompt.CryptoObject(cipher),
    )
  }

  private fun hoiCong() {
    dangHoi = true
    val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
      override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { mo(null) }
      override fun onAuthenticationError(ma: Int, chuoi: CharSequence) { hienLoi("$chuoi", "Thử lại") { hoi() } }
    })
    prompt.authenticate(
      BiometricPrompt.PromptInfo.Builder()
        .setTitle("Mở khoá ứng dụng")
        .setAllowedAuthenticators(congGiaoDien())
        .setConfirmationRequired(false)
        .build(),
    )
  }

  private fun mo(cipher: javax.crypto.Cipher?) {
    PhienUngDung.moKhoa(cipher)
    finish()
  }

  private fun hienLoi(chuoi: String, nhanNut: String, tuDongHoiLai: Boolean = false, bam: () -> Unit) {
    dangHoi = false
    tuDongHoi = tuDongHoiLai
    thongBao.text = chuoi
    nut.text = nhanNut
    nut.setOnClickListener { bam() }
  }

  companion object {
    /** FLAG_SECURE + tắt ảnh "Gần đây" - như MainActivity (ADR-0006 mục 5). Gọi TRƯỚC super.onCreate. */
    fun baoVeCuaSo(a: Activity) {
      a.window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) a.setRecentsScreenshotEnabled(false)
    }

    /** Gọi trong `onResume` của mọi Activity có nội dung: đang khoá ⇒ phủ màn khoá lên. */
    fun canMo(a: Activity) {
      if (PhienUngDung.dangKhoa) {
        a.startActivity(Intent(a, KhoaActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION))
      }
    }
  }
}
