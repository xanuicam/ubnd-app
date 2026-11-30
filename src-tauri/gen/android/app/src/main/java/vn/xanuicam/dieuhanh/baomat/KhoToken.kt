package vn.xanuicam.dieuhanh.baomat

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.spec.MGF1ParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource

/**
 * Cất refresh token trên máy, mở bằng sinh trắc (ADR-0007).
 *
 * Mã hoá LAI: mỗi lần ghi sinh một khoá AES-256-GCM ngẫu nhiên mã hoá token, rồi bọc khoá đó bằng khoá CÔNG KHAI RSA
 * của một cặp khoá trong Android Keystore. Khoá RIÊNG không bao giờ rời Keystore (StrongBox nếu máy có) và chỉ dùng được
 * sau BiometricPrompt lớp BIOMETRIC_STRONG cho ĐÚNG lượt giải mã đó (`CryptoObject`, xác thực theo từng lần dùng).
 *
 * Vì sao không dùng một khoá AES đối xứng gắn sinh trắc: refresh token XOAY VÒNG mỗi lần làm mới (ADR 009 mục 5), nên
 * phải GHI lại sau mỗi lần làm mới - với khoá AES đòi xác thực thì mỗi lần ghi lại hỏi vân tay. Khoá công khai ghi được
 * bất cứ lúc nào mà không mở được gì: kẻ có quyền chạy mã trong app lúc màn đang khoá chỉ ghi đè, không đọc ra.
 *
 * `setInvalidatedByBiometricEnrollment(true)`: thêm một vân tay/khuôn mặt mới vào máy ⇒ khoá riêng chết vĩnh viễn ⇒
 * phải đăng nhập lại. Người mượn máy tự đăng ký vân tay của mình không mở được phiên của cán bộ.
 */
class KhoToken(context: Context) {
  private val prefs = context.applicationContext.getSharedPreferences(TEP, Context.MODE_PRIVATE)

  /** Có token đã cất (và cặp khoá còn đó). */
  fun coToken(): Boolean = prefs.contains(KHOA_BLOB) && laycap() != null

  /**
   * Ghi token. Trả `false` khi máy không tạo được khoá gắn sinh trắc (chưa đăng ký vân tay/khuôn mặt lớp mạnh) - khi đó
   * phiên ứng dụng chỉ sống trong bộ nhớ tới lần khoá kế tiếp, KHÔNG hạ xuống cất không bảo vệ.
   */
  fun ghi(token: String): Boolean {
    val pub = try {
      (laycap() ?: taoCap())?.certificate?.publicKey
    } catch (e: Exception) {
      null
    } ?: return false
    return try {
      // Dùng bản sao khoá công khai NGOÀI Keystore: thao tác khoá công khai không cần xác thực, nhưng nhà cung cấp
      // Keystore trên vài máy vẫn từ chối mã hoá bằng khoá thuộc cặp đòi xác thực.
      val pubNgoai = KeyFactory.getInstance(pub.algorithm).generatePublic(X509EncodedKeySpec(pub.encoded))
      val aes = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
      val rsa = Cipher.getInstance(RSA_OAEP).apply { init(Cipher.ENCRYPT_MODE, pubNgoai, OAEP) }
      val boc = rsa.doFinal(aes.encoded)
      val gcm = Cipher.getInstance(AES_GCM).apply { init(Cipher.ENCRYPT_MODE, aes) }
      val ma = gcm.doFinal(token.toByteArray(Charsets.UTF_8))
      val blob = java.io.ByteArrayOutputStream().apply {
        write(PHIEN_BAN)
        write(boc.size shr 8); write(boc.size and 0xff); write(boc)
        write(gcm.iv.size); write(gcm.iv)
        write(ma)
      }.toByteArray()
      prefs.edit().putString(KHOA_BLOB, Base64Url.ma(blob)).commit()
    } catch (e: Exception) {
      false
    }
  }

  /** Cipher RSA đã init GIẢI MÃ - đưa vào BiometricPrompt.CryptoObject. `null` ⇒ không có token/khoá đã chết (đã dọn). */
  fun cipherGiaiMa(): Cipher? {
    val rieng = laycap()?.privateKey ?: run { xoa(); return null }
    return try {
      Cipher.getInstance(RSA_OAEP).apply { init(Cipher.DECRYPT_MODE, rieng, OAEP) }
    } catch (e: KeyPermanentlyInvalidatedException) {
      // Đã thêm sinh trắc mới vào máy (hoặc tắt khoá màn hình): khoá riêng vô hiệu vĩnh viễn ⇒ bỏ phiên.
      xoa(); null
    } catch (e: Exception) {
      null
    }
  }

  /** Giải mã bằng cipher ĐÃ được BiometricPrompt mở. */
  fun doc(daMo: Cipher): String? = try {
    val blob = Base64Url.giai(prefs.getString(KHOA_BLOB, null) ?: return null)
    require(blob[0].toInt() == PHIEN_BAN)
    var i = 1
    val dai = (blob[i].toInt() and 0xff shl 8) or (blob[i + 1].toInt() and 0xff); i += 2
    val boc = blob.copyOfRange(i, i + dai); i += dai
    val ivDai = blob[i].toInt() and 0xff; i += 1
    val iv = blob.copyOfRange(i, i + ivDai); i += ivDai
    val khoaAes = javax.crypto.spec.SecretKeySpec(daMo.doFinal(boc), "AES")
    val gcm = Cipher.getInstance(AES_GCM).apply { init(Cipher.DECRYPT_MODE, khoaAes, GCMParameterSpec(128, iv)) }
    String(gcm.doFinal(blob.copyOfRange(i, blob.size)), Charsets.UTF_8)
  } catch (e: Exception) {
    null
  }

  /** Đăng xuất / phiên chết: xoá token VÀ cặp khoá (lượt đăng nhập sau sinh cặp mới). */
  fun xoa() {
    prefs.edit().remove(KHOA_BLOB).commit()
    try {
      KeyStore.getInstance(KEYSTORE).apply { load(null) }.deleteEntry(BI_DANH)
    } catch (e: Exception) {
      // Không có khoá để xoá - đúng trạng thái mong muốn.
    }
  }

  private fun laycap(): KeyStore.PrivateKeyEntry? = try {
    val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
    ks.getEntry(BI_DANH, null) as? KeyStore.PrivateKeyEntry
  } catch (e: Exception) {
    null
  }

  private fun taoCap(): KeyStore.PrivateKeyEntry? {
    fun spec(strongBox: Boolean): KeyGenParameterSpec {
      val b = KeyGenParameterSpec.Builder(BI_DANH, KeyProperties.PURPOSE_DECRYPT or KeyProperties.PURPOSE_ENCRYPT)
        .setKeySize(2048)
        .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA1)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
        .setUserAuthenticationRequired(true)
        .setInvalidatedByBiometricEnrollment(true)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        // 0 giây = xác thực cho TỪNG lần dùng (bắt buộc CryptoObject), chỉ nhận sinh trắc lớp mạnh - không nhận mã PIN.
        b.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
      }
      if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) b.setIsStrongBoxBacked(true)
      return b.build()
    }
    for (strongBox in listOf(true, false)) {
      try {
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, KEYSTORE).apply { initialize(spec(strongBox)) }.generateKeyPair()
        return laycap()
      } catch (e: StrongBoxUnavailableException) {
        continue
      } catch (e: Exception) {
        // Thường gặp: máy chưa đăng ký sinh trắc lớp mạnh ⇒ Keystore từ chối tạo khoá đòi xác thực sinh trắc.
        if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) continue
        return null
      }
    }
    return null
  }

  companion object {
    private const val KEYSTORE = "AndroidKeyStore"
    private const val BI_DANH = "ubnd_phien_ung_dung_v1"
    private const val TEP = "phien_ung_dung"
    private const val KHOA_BLOB = "rt_v1"
    private const val PHIEN_BAN = 1
    private const val RSA_OAEP = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding"
    private const val AES_GCM = "AES/GCM/NoPadding"

    /** MGF1 dùng SHA-1: Keystore trước Android 13 chỉ hỗ trợ MGF1-SHA1 khi giải mã OAEP; digest chính vẫn SHA-256. */
    private val OAEP = OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT)
  }
}
