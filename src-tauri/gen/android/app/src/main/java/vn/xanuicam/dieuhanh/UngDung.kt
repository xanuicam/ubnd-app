package vn.xanuicam.dieuhanh

import android.app.Application
import vn.xanuicam.dieuhanh.baomat.PhienUngDung

/** Khởi tạo trạng thái bảo mật MỘT lần cho cả tiến trình, trước mọi Activity (ADR-0007). */
class UngDung : Application() {
  override fun onCreate() {
    super.onCreate()
    PhienUngDung.khoiTao(this)
  }
}
