package vn.xanuicam.dieuhanh.baomat

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Nhận `vn.xanuicam.dieuhanh:/callback?...` từ Custom Tab rồi chuyển NGAY cho [BaoMatActivity] (đóng Custom Tab nhờ
 * CLEAR_TOP). Không xử lý gì ở đây: mọi kiểm tra (state, iss, lượt đang chờ) ở [Oidc.docCallback].
 *
 * Activity này buộc phải `exported` (trình duyệt gọi vào), nên app khác cũng gửi intent tới được - một callback giả không
 * mang đúng `state` của lượt đang chờ bị từ chối, và mã uỷ quyền chặn được cũng vô dụng khi không có code_verifier (PKCE).
 */
class CallbackActivity : Activity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val uri = intent?.data
    if (uri != null) {
      startActivity(
        Intent(this, BaoMatActivity::class.java)
          .putExtra(BaoMatActivity.EXTRA_CALLBACK, uri)
          .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
      )
    }
    finish()
  }
}
