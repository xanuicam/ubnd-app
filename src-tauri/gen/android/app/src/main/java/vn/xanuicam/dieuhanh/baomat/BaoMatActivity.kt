package vn.xanuicam.dieuhanh.baomat

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.content.IntentCompat

/**
 * Màn "Bảo mật ứng dụng" (ADR-0007): đăng nhập ứng dụng bằng Custom Tab, xem trạng thái, đăng xuất ứng dụng.
 *
 * Mở từ lối tắt trên biểu tượng app (`res/xml/shortcuts.xml`), chạy ở task RIÊNG (`taskAffinity`) để launcher mở lối tắt
 * (cờ CLEAR_TASK) không xoá WebView đang làm việc dở. Phiên ứng dụng KHÁC phiên của trang `dieuhanh.` trong WebView:
 * trang vẫn đăng nhập SSO cookie như trình duyệt (ADR 009 cấm đổi bearer native thành cookie). Phiên ứng dụng dành cho
 * tính năng native (bộ quét QR xác nhận đăng nhập - pha sau).
 */
class BaoMatActivity : AppCompatActivity() {
  private lateinit var trangThai: TextView
  private lateinit var nutChinh: Button
  private lateinit var nutPhu: Button
  private var dangBan = false

  override fun onCreate(savedInstanceState: Bundle?) {
    KhoaActivity.baoVeCuaSo(this)
    super.onCreate(savedInstanceState)
    val pad = (24 * resources.displayMetrics.density).toInt()
    trangThai = TextView(this).apply { textSize = 16f }
    nutChinh = Button(this)
    nutPhu = Button(this)
    setContentView(LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      gravity = Gravity.CENTER_HORIZONTAL
      setPadding(pad, pad * 2, pad, pad)
      addView(TextView(context).apply { text = "Bảo mật ứng dụng"; textSize = 22f })
      addView(trangThai, LinearLayout.LayoutParams(-1, -2).apply { topMargin = pad })
      addView(nutChinh, LinearLayout.LayoutParams(-1, -2).apply { topMargin = pad })
      addView(nutPhu, LinearLayout.LayoutParams(-1, -2))
    })
    xuLyIntent(intent)
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    xuLyIntent(intent)
  }

  override fun onResume() {
    super.onResume()
    KhoaActivity.canMo(this)
    if (!dangBan) veLai()
  }

  private fun xuLyIntent(i: Intent?) {
    val uri: Uri = i?.let { IntentCompat.getParcelableExtra(it, EXTRA_CALLBACK, Uri::class.java) } ?: return
    i.removeExtra(EXTRA_CALLBACK)
    dangBan = true
    hien("Đang hoàn tất đăng nhập...", null, null)
    PhienUngDung.xuLyCallback(uri) { r ->
      dangBan = false
      r.fold(
        onSuccess = { kq ->
          veLai(
            if (kq.daCatTrenMay) "Đã đăng nhập ứng dụng. Lần sau mở app bằng vân tay/khuôn mặt là dùng tiếp được phiên này."
            else "Đã đăng nhập ứng dụng, nhưng máy chưa đăng ký vân tay/khuôn mặt lớp mạnh nên phiên KHÔNG được cất - " +
              "lần khoá sau phải đăng nhập lại."
          )
        },
        onFailure = { veLai("Đăng nhập không thành công: ${it.message}") },
      )
    }
  }

  private fun veLai(ghiChu: String? = null) {
    val dau = ghiChu?.let { "$it\n\n" } ?: ""
    when (PhienUngDung.tinhTrang()) {
      PhienUngDung.TinhTrang.CHUA_DANG_NHAP -> hien(
        dau + "Chưa đăng nhập ứng dụng. Đăng nhập mở trang id.xanuicam.vn trong trình duyệt an toàn của máy - ứng dụng " +
          "không thấy mật khẩu bạn gõ.",
        "Đăng nhập ứng dụng" to { dangNhap() }, null,
      )
      PhienUngDung.TinhTrang.DA_CAT_CHUA_MO -> hien(
        dau + "Có phiên đăng nhập trên máy nhưng đang khoá - lần mở khoá trước dùng mã khoá máy. Khoá lại rồi mở bằng " +
          "vân tay/khuôn mặt để dùng phiên này.",
        "Khoá ứng dụng ngay" to { PhienUngDung.khoa(); KhoaActivity.canMo(this) },
        "Đăng xuất ứng dụng" to { PhienUngDung.dangXuat(); veLai() },
      )
      PhienUngDung.TinhTrang.DANG_NHAP -> {
        hien(dau + "Đã đăng nhập ứng dụng.", "Kiểm tra phiên" to { kiemTra() }, "Đăng xuất ứng dụng" to { PhienUngDung.dangXuat(); veLai() })
      }
    }
  }

  private fun kiemTra() {
    dangBan = true
    hien("Đang kiểm tra phiên...", null, null)
    PhienUngDung.layTen { r ->
      dangBan = false
      veLai(r.fold({ "Phiên ứng dụng hoạt động - tài khoản: $it." }, { "Không kiểm tra được phiên: ${it.message}" }))
    }
  }

  private fun dangNhap() {
    val url = PhienUngDung.batDauDangNhap()
    // Custom Tab (RFC 8252 mục 8.12): trang đăng nhập chạy trong trình duyệt, không trong WebView của app. Máy không có
    // trình duyệt hỗ trợ Custom Tab thì thư viện tự mở trình duyệt mặc định - vẫn đúng yêu cầu.
    CustomTabsIntent.Builder().setShareState(CustomTabsIntent.SHARE_STATE_OFF).build().launchUrl(this, Uri.parse(url))
  }

  private fun hien(chuoi: String, chinh: Pair<String, () -> Unit>?, phu: Pair<String, () -> Unit>?) {
    trangThai.text = chuoi
    for ((nut, hd) in listOf(nutChinh to chinh, nutPhu to phu)) {
      nut.visibility = if (hd == null) android.view.View.GONE else android.view.View.VISIBLE
      if (hd != null) {
        nut.text = hd.first
        nut.setOnClickListener { hd.second() }
      }
    }
  }

  companion object {
    const val EXTRA_CALLBACK = "vn.xanuicam.dieuhanh.CALLBACK"
  }
}
