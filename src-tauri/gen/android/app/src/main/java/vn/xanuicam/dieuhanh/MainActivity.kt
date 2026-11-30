package vn.xanuicam.dieuhanh

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.enableEdgeToEdge
import vn.xanuicam.dieuhanh.baomat.KhoaActivity

class MainActivity : TauriActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    // FLAG_SECURE cho TOÀN app (ADR-0005): vỏ chỉ là WebView nạp dieuhanh., trang không có IPC nên vỏ không biết màn
    // nào chứa dữ liệu công dân - mà hầu hết các màn đều có. Chặn chụp/quay màn hình, ứng dụng quay màn hình nền và ảnh
    // thu nhỏ ở màn "Gần đây". Đặt TRƯỚC super.onCreate để khung hình đầu tiên đã được bảo vệ.
    window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      setRecentsScreenshotEnabled(false)
    }
    enableEdgeToEdge()
    super.onCreate(savedInstanceState)
  }

  override fun onResume() {
    super.onResume()
    // Khởi động và quay lại sau > 60 giây ở nền: phủ màn khoá sinh trắc lên WebView (ADR-0007).
    KhoaActivity.canMo(this)
  }
}
