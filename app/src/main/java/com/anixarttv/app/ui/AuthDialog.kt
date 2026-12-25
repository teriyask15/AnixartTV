package com.anixarttv.app.ui

import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.Window
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.anixarttv.app.AnixartTvApp
import com.anixarttv.app.databinding.DialogQrAuthBinding
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class AuthDialog(
    private val activity: AppCompatActivity,
    private val onSignedIn: () -> Unit
) {

    private var dialog: Dialog? = null
    private var pollJob: Job? = null
    private lateinit var binding: DialogQrAuthBinding

    fun show() {
        binding = DialogQrAuthBinding.inflate(LayoutInflater.from(activity))
        val dlg = Dialog(activity)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.setContentView(binding.root)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dlg.setOnDismissListener {
            pollJob?.cancel()
            pollJob = null
        }
        dialog = dlg

        binding.btnTabQr.isSelected = true
        binding.btnTabPassword.isSelected = false

        binding.btnTabQr.setOnClickListener {
            switchMode(isQr = true)
        }
        binding.btnTabPassword.setOnClickListener {
            switchMode(isQr = false)
        }
        binding.btnQrRefresh.setOnClickListener {
            startQrFlow()
        }
        binding.btnPasswordSignIn.setOnClickListener {
            performPasswordLogin()
        }
        binding.btnAuthClose.setOnClickListener {
            dlg.dismiss()
        }

        dlg.show()
        val widthPx = (520 * activity.resources.displayMetrics.density).toInt()
        dlg.window?.setLayout(widthPx, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
        binding.btnQrRefresh.requestFocus()
        startQrFlow()
    }

    private fun switchMode(isQr: Boolean) {
        binding.btnTabQr.isSelected = isQr
        binding.btnTabPassword.isSelected = !isQr
        binding.panelQrAuth.visibility = if (isQr) View.VISIBLE else View.GONE
        binding.panelPasswordAuth.visibility = if (isQr) View.GONE else View.VISIBLE
        if (isQr) {
            startQrFlow()
        } else {
            pollJob?.cancel()
            binding.edtLogin.requestFocus()
        }
    }

    private fun startQrFlow() {
        pollJob?.cancel()
        binding.txtQrPin.text = "----"
        binding.txtQrStatus.text = "Создаём QR-код…"
        binding.imgQrCode.setImageBitmap(null)

        pollJob = activity.lifecycleScope.launch {
            try {
                val created = AnixartTvApp.api.qrCreate()
                val key = created.key
                if (created.code != 0 || key.isNullOrBlank()) {
                    binding.txtQrStatus.text = "Не удалось создать QR (код ${created.code}). Попробуйте логин и пароль."
                    return@launch
                }
                val secret = created.secret
                val pin = created.pin.orEmpty()
                val qrUrl = "https://anixart.tv/sign-in/qr/$key"
                binding.imgQrCode.setImageBitmap(generateQrBitmap(qrUrl, 440))
                binding.txtQrPin.text = if (pin.isNotBlank()) pin else "----"
                binding.txtQrStatus.text = "Ожидание подтверждения на телефоне…"

                val intervalMs = created.pollInterval.coerceIn(2, 6) * 1000L
                val deadlineMs = System.currentTimeMillis() + created.expiresIn.coerceIn(60, 600) * 1000L

                while (System.currentTimeMillis() < deadlineMs && dialog?.isShowing == true) {
                    delay(intervalMs)
                    val status = try {
                        AnixartTvApp.api.qrStatus(key, secret)
                    } catch (_: Exception) {
                        continue
                    }

                    val token = status.profileToken?.token
                    if (!token.isNullOrBlank()) {
                        val p = status.profile
                        val id = status.profileToken.id.takeIf { it > 0L } ?: (p?.id ?: 0L)
                        AnixartTvApp.prefs.saveAuth(
                            token = token,
                            profileId = id,
                            login = p?.login.orEmpty().ifBlank { "Профиль" },
                            avatar = p?.avatar
                        )
                        Toast.makeText(activity, "Вы вошли как ${AnixartTvApp.prefs.profileLogin}", Toast.LENGTH_SHORT).show()
                        dialog?.dismiss()
                        onSignedIn()
                        return@launch
                    }

                    when (status.status?.lowercase()) {
                        "expired", "cancelled", "denied" -> {
                            binding.txtQrStatus.text = "Срок действия кода истёк. Нажмите «Обновить QR»."
                            return@launch
                        }
                    }
                }
                binding.txtQrStatus.text = "Время ожидания истекло. Нажмите «Обновить QR»."
            } catch (e: Exception) {
                binding.txtQrStatus.text = "Ошибка сети: ${e.message ?: "недоступно"}"
            }
        }
    }

    private fun performPasswordLogin() {
        val login = binding.edtLogin.text?.toString()?.trim().orEmpty()
        val password = binding.edtPassword.text?.toString().orEmpty()
        if (login.isEmpty() || password.isEmpty()) {
            binding.txtPasswordError.visibility = View.VISIBLE
            binding.txtPasswordError.text = "Введите логин и пароль"
            return
        }

        binding.txtPasswordError.visibility = View.GONE
        binding.btnPasswordSignIn.isEnabled = false
        binding.btnPasswordSignIn.text = "Вход…"

        activity.lifecycleScope.launch {
            try {
                val res = AnixartTvApp.api.signIn(login, password)
                val token = res.profileToken?.token
                if (res.code == 0 && !token.isNullOrBlank()) {
                    val p = res.profile
                    val id = res.profileToken.id.takeIf { it > 0L } ?: (p?.id ?: 0L)
                    AnixartTvApp.prefs.saveAuth(
                        token = token,
                        profileId = id,
                        login = p?.login.orEmpty().ifBlank { login },
                        avatar = p?.avatar
                    )
                    Toast.makeText(activity, "Вы вошли как ${AnixartTvApp.prefs.profileLogin}", Toast.LENGTH_SHORT).show()
                    dialog?.dismiss()
                    onSignedIn()
                } else {
                    binding.txtPasswordError.visibility = View.VISIBLE
                    binding.txtPasswordError.text = when (res.code) {
                        1 -> "Неверный логин или пароль"
                        2 -> "Неверный пароль"
                        else -> "Не удалось войти (код ${res.code})"
                    }
                }
            } catch (e: Exception) {
                binding.txtPasswordError.visibility = View.VISIBLE
                binding.txtPasswordError.text = "Ошибка сети: ${e.message ?: "недоступно"}"
            } finally {
                binding.btnPasswordSignIn.isEnabled = true
                binding.btnPasswordSignIn.text = "Войти"
            }
        }
    }

    private fun generateQrBitmap(content: String, size: Int): Bitmap {
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        for (x in 0 until size) {
            for (y in 0 until size) {
                bmp.setPixel(x, y, if (matrix.get(x, y)) Color.BLACK else Color.WHITE)
            }
        }
        return bmp
    }
}
