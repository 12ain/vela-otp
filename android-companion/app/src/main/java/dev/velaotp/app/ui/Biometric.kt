package dev.velaotp.app.ui

import android.content.Context
import android.os.Build
import android.security.keystore.KeyPermanentlyInvalidatedException
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import dev.velaotp.app.data.BiometricKey
import javax.crypto.Cipher

/** Result of a system biometric / device-credential prompt. */
sealed class BioOutcome {
    /** [cipher] is non-null on API 30+ (per-use crypto binding), null on the API 28/29 time-bound path. */
    data class Success(val cipher: Cipher?) : BioOutcome()

    /** The Keystore key is gone or was invalidated (biometric enrollment changed): re-bind needed. */
    data object Invalidated : BioOutcome()

    /** The prompt could not be shown or authentication hit a lockout: show [message]. */
    data class Failed(val message: String) : BioOutcome()

    /** User dismissed the prompt: stay silent and let them use the PIN keypad. */
    data object Cancelled : BioOutcome()
}

/**
 * Thin wrapper over androidx BiometricPrompt. The prompt accepts the system's strong biometrics
 * (fingerprint / face) and falls back to the device credential (lock pattern, PIN or password),
 * so any successful system authentication unlocks the vault.
 */
object BiometricGate {
    /**
     * API 30+ supports strong biometrics combined with the device credential. Android 10 and below
     * rejects that combination, so weak biometrics (which include strong) + credential are used.
     */
    fun allowedAuthenticators(): Int =
        if (Build.VERSION.SDK_INT >= 30) {
            BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        } else {
            BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        }

    fun canAuthenticate(context: Context): Int =
        BiometricManager.from(context).canAuthenticate(allowedAuthenticators())

    fun unavailableMessage(context: Context): String = when (canAuthenticate(context)) {
        BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> "请先在系统设置中录入指纹或设置锁屏密码"
        BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE, BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE ->
            "此设备暂不支持指纹或锁屏密码验证"
        else -> "系统身份验证暂不可用，请稍后重试"
    }

    /** Enable flow: create the wrapping key and bind it to a fresh system authentication. */
    fun promptEnable(activity: FragmentActivity, onOutcome: (BioOutcome) -> Unit) {
        if (canAuthenticate(activity) != BiometricManager.BIOMETRIC_SUCCESS) {
            onOutcome(BioOutcome.Failed(unavailableMessage(activity)))
            return
        }
        val cipher: Cipher? = if (BiometricKey.cryptoBound()) {
            try {
                BiometricKey.encryptCipher()
            } catch (_: Throwable) {
                onOutcome(BioOutcome.Failed("无法创建本机安全密钥，请重试"))
                return
            }
        } else {
            null
        }
        launch(activity, "开启指纹 / 图案解锁", "验证身份以绑定本机加密密钥", cipher, onOutcome)
    }

    /** Unlock flow: decrypt the stored bio wrap after a fresh system authentication. */
    fun promptUnlock(activity: FragmentActivity, blob: String, onOutcome: (BioOutcome) -> Unit) {
        if (canAuthenticate(activity) != BiometricManager.BIOMETRIC_SUCCESS) {
            onOutcome(BioOutcome.Failed(unavailableMessage(activity)))
            return
        }
        val cipher: Cipher? = if (BiometricKey.cryptoBound()) {
            try {
                BiometricKey.decryptCipher(blob)
            } catch (_: KeyPermanentlyInvalidatedException) {
                onOutcome(BioOutcome.Invalidated)
                return
            } catch (_: Throwable) {
                // Missing or unreadable key: the stored wrap can never be used again.
                onOutcome(BioOutcome.Invalidated)
                return
            }
        } else {
            null
        }
        launch(activity, "解锁腕上验证器", "使用指纹或锁屏图案 / 密码", cipher, onOutcome)
    }

    private fun launch(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        cipher: Cipher?,
        onOutcome: (BioOutcome) -> Unit
    ) {
        val prompt = BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onOutcome(BioOutcome.Success(result.cryptoObject?.cipher ?: cipher))
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    onOutcome(
                        when (errorCode) {
                            BiometricPrompt.ERROR_USER_CANCELED,
                            BiometricPrompt.ERROR_NEGATIVE_BUTTON,
                            BiometricPrompt.ERROR_CANCELED -> BioOutcome.Cancelled
                            BiometricPrompt.ERROR_LOCKOUT ->
                                BioOutcome.Failed("尝试次数过多，请稍后再试或使用 PIN 解锁")
                            BiometricPrompt.ERROR_LOCKOUT_PERMANENT ->
                                BioOutcome.Failed("生物识别已暂时停用，请使用 PIN 解锁")
                            // Hardware busy/unavailable, no biometrics left, etc.: stay quiet and
                            // fall back to the always-available PIN keypad.
                            else -> BioOutcome.Cancelled
                        }
                    )
                }

                override fun onAuthenticationFailed() {
                    // Single mismatch: the system prompt stays up and shows its own hint.
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(allowedAuthenticators())
            .setConfirmationRequired(false)
            .build()
        try {
            if (cipher != null) {
                prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
            } else {
                prompt.authenticate(info)
            }
        } catch (_: Throwable) {
            onOutcome(BioOutcome.Failed("无法调起系统身份验证"))
        }
    }
}
