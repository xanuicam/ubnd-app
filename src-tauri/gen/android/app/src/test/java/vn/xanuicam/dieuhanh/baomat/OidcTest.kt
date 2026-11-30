package vn.xanuicam.dieuhanh.baomat

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.URLDecoder

class OidcTest {
  private val luot = Oidc.LuotDangNhap(verifier = "v".repeat(43), state = "s".repeat(43), nonce = "n".repeat(43), taoLuc = 1_000L)

  private fun idToken(claim: Map<String, Any?>): String {
    val j = JSONObject()
    claim.forEach { (k, v) -> j.put(k, v) }
    return Base64Url.ma("{\"alg\":\"ES256\"}".toByteArray()) + "." + Base64Url.ma(j.toString().toByteArray()) + ".chu-ky"
  }

  private val claimDung = mapOf<String, Any?>(
    "iss" to Oidc.ISSUER, "aud" to Oidc.CLIENT_ID, "sub" to "42", "nonce" to "n".repeat(43), "exp" to 2_000L, "iat" to 1_700L,
  )

  private fun loi(khoi: () -> Unit): String = try {
    khoi(); fail("phải ném lỗi"); ""
  } catch (e: Oidc.LoiOAuth) {
    e.ma
  }

  @Test fun `S256 khop vector chuan RFC 7636 phu luc B`() {
    assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", Oidc.challengeS256("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
  }

  @Test fun `verifier ngau nhien dung bo ky tu va do dai RFC 7636`() {
    val v = Oidc.chuoiNgauNhien()
    assertEquals(43, v.length)
    assertTrue(Regex("^[A-Za-z0-9_-]+$").matches(v))
    assertNotEquals(v, Oidc.chuoiNgauNhien())
  }

  @Test fun `base64url khu hoi moi do dai`() {
    for (n in 0..40) {
      val b = ByteArray(n) { (it * 37 + 11).toByte() }
      assertTrue(b.contentEquals(Base64Url.giai(Base64Url.ma(b))))
    }
    assertEquals("-_8", Base64Url.ma(byteArrayOf(0xfb.toByte(), 0xff.toByte())))
  }

  @Test fun `url uy quyen mang du tham so va chi S256`() {
    val url = Oidc.urlUyQuyen(luot)
    assertTrue(url.startsWith("https://id.xanuicam.vn/authorize?"))
    val ts = url.substringAfter('?').split('&').associate {
      val (k, v) = it.split('=', limit = 2); k to URLDecoder.decode(v, "UTF-8")
    }
    assertEquals(Oidc.CLIENT_ID, ts["client_id"])
    assertEquals("vn.xanuicam.dieuhanh:/callback", ts["redirect_uri"])
    assertEquals("code", ts["response_type"])
    assertEquals("S256", ts["code_challenge_method"])
    assertEquals(Oidc.challengeS256(luot.verifier), ts["code_challenge"])
    assertEquals(luot.state, ts["state"])
    assertEquals(luot.nonce, ts["nonce"])
    assertFalse("verifier không bao giờ rời app qua URL", url.contains(luot.verifier))
  }

  private val callbackDung = mapOf("code" to "ma-uy-quyen", "state" to "s".repeat(43), "iss" to Oidc.ISSUER)

  @Test fun `callback dung tra ma`() {
    assertEquals(Oidc.KetQuaCallback.Ma("ma-uy-quyen"), Oidc.docCallback("/callback", callbackDung, luot, 2_000L))
  }

  @Test fun `callback tu choi khi state lech, thieu iss, iss la, khong co luot, qua han, sai duong dan`() {
    fun laLoi(k: Oidc.KetQuaCallback) = assertTrue(k.toString(), k is Oidc.KetQuaCallback.Loi)
    laLoi(Oidc.docCallback("/callback", callbackDung + ("state" to "s".repeat(42) + "x"), luot, 2_000L))
    laLoi(Oidc.docCallback("/callback", callbackDung - "state", luot, 2_000L))
    laLoi(Oidc.docCallback("/callback", callbackDung - "iss", luot, 2_000L))
    laLoi(Oidc.docCallback("/callback", callbackDung + ("iss" to "https://ke-gian.example/api/oidc"), luot, 2_000L))
    laLoi(Oidc.docCallback("/callback", callbackDung, null, 2_000L))
    laLoi(Oidc.docCallback("/callback", callbackDung, luot, luot.taoLuc + Oidc.HAN_LUOT_MS + 1))
    laLoi(Oidc.docCallback("/khac", callbackDung, luot, 2_000L))
    laLoi(Oidc.docCallback("/callback", callbackDung - "code", luot, 2_000L))
  }

  @Test fun `callback error chi duoc doc sau khi state khop`() {
    val k = Oidc.docCallback("/callback", mapOf("error" to "access_denied", "state" to "khac"), luot, 2_000L)
    assertEquals("Phản hồi đăng nhập không khớp lượt đang chờ.", (k as Oidc.KetQuaCallback.Loi).lyDo)
    val k2 = Oidc.docCallback("/callback", mapOf("error" to "access_denied", "state" to luot.state), luot, 2_000L)
    assertEquals("Bạn đã từ chối cho phép ứng dụng.", (k2 as Oidc.KetQuaCallback.Loi).lyDo)
  }

  @Test fun `than doi ma mang verifier, lam moi va thu hoi mang client_id`() {
    val t = Oidc.thanDoiMa("abc", luot)
    assertEquals("authorization_code", t["grant_type"])
    assertEquals(luot.verifier, t["code_verifier"])
    assertEquals(Oidc.REDIRECT_URI, t["redirect_uri"])
    assertEquals(Oidc.CLIENT_ID, Oidc.thanLamMoi("rt")["client_id"])
    assertEquals("rt", Oidc.thanThuHoi("rt")["token"])
  }

  @Test fun `phan hoi token hop le`() {
    val bo = Oidc.docPhanHoiToken(200, """{"token_type":"Bearer","expires_in":600,"access_token":"at","refresh_token":"rt","id_token":"x.y.z"}""", 0L)
    assertEquals("at", bo.accessToken)
    assertEquals("rt", bo.refreshToken)
    assertEquals((600 - 30) * 1000L, bo.hetHanLuc)
  }

  @Test fun `phan hoi token loi va thieu truong`() {
    assertEquals("invalid_grant", loi { Oidc.docPhanHoiToken(400, """{"error":"invalid_grant"}""", 0L) })
    assertEquals("invalid_response", loi { Oidc.docPhanHoiToken(200, """{"token_type":"Bearer","access_token":"at"}""", 0L) })
    assertEquals("invalid_response", loi { Oidc.docPhanHoiToken(200, """{"token_type":"mac","access_token":"at","refresh_token":"rt"}""", 0L) })
    assertEquals("invalid_response", loi { Oidc.docPhanHoiToken(502, "<html>", 0L) })
  }

  @Test fun `id_token dung`() {
    assertEquals("42", Oidc.kiemIdToken(idToken(claimDung), "n".repeat(43), 1_800L).getString("sub"))
  }

  @Test fun `id_token sai iss aud nonce, het han, tuong lai, thieu sub`() {
    val n = "n".repeat(43)
    assertEquals("invalid_id_token", loi { Oidc.kiemIdToken(idToken(claimDung + ("iss" to "https://khac")), n, 1_800L) })
    assertEquals("invalid_id_token", loi { Oidc.kiemIdToken(idToken(claimDung + ("aud" to "client-khac")), n, 1_800L) })
    assertEquals("invalid_id_token", loi { Oidc.kiemIdToken(idToken(claimDung), "nonce-khac", 1_800L) })
    assertEquals("invalid_id_token", loi { Oidc.kiemIdToken(idToken(claimDung), n, 2_000L + 121L) })
    assertEquals("invalid_id_token", loi { Oidc.kiemIdToken(idToken(claimDung), n, 1_700L - 121L) })
    assertEquals("invalid_id_token", loi { Oidc.kiemIdToken(idToken(claimDung - "sub"), n, 1_800L) })
    assertEquals("invalid_id_token", loi { Oidc.kiemIdToken("hai.phan", n, 1_800L) })
  }

  @Test fun `id_token aud mang - nhieu aud bat buoc azp`() {
    val n = "n".repeat(43)
    val mot = claimDung + ("aud" to org.json.JSONArray(listOf(Oidc.CLIENT_ID)))
    assertEquals("42", Oidc.kiemIdToken(idToken(mot), n, 1_800L).getString("sub"))
    val nhieu = claimDung + ("aud" to org.json.JSONArray(listOf(Oidc.CLIENT_ID, "khac")))
    assertEquals("invalid_id_token", loi { Oidc.kiemIdToken(idToken(nhieu), n, 1_800L) })
    assertEquals("42", Oidc.kiemIdToken(idToken(nhieu + ("azp" to Oidc.CLIENT_ID)), n, 1_800L).getString("sub"))
  }
}
