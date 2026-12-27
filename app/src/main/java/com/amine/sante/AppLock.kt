package com.amine.sante

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.hardware.fingerprint.FingerprintManager
import android.os.Build
import android.os.CancellationSignal
import java.util.concurrent.Executor
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * v2.5 : verrouillage par empreinte digitale (idée 14 de la 4e liste,
 * demandée le 2026-12-19).
 *
 * Invite biométrique officielle Android (BiometricPrompt du système,
 * aucune librairie externe) : empreinte digitale, reconnaissance faciale
 * si l'appareil la propose comme biométrie forte, et repli sur le code
 * PIN / schéma / mot de passe du téléphone. Jamais de blocage définitif :
 * tant que le code du téléphone est connu, l'entrée reste possible.
 */
object AppLock {

    enum class Status {
        OK,                 // empreinte enregistrée + code du téléphone présent
        NONE_ENROLLED,      // aucune empreinte enregistrée sur le téléphone
        NO_HARDWARE,        // pas de capteur biométrique
        NO_DEVICE_CREDENTIAL, // pas de code PIN/schéma sur le téléphone
        UNSUPPORTED,        // Android trop ancien (< 9)
        UNAVAILABLE         // biométrie temporairement indisponible
    }

    // --- v2.9.4 : code personnel de l'application ---
    // Stocké dans un fichier de préférences séparé, haché salé
    // (PBKDF2), jamais en clair, jamais dans les sauvegardes.
    private fun codePrefs(c: Context) =
        c.getSharedPreferences("amine_sante_security", Context.MODE_PRIVATE)

    fun hasAppCode(c: Context): Boolean =
       !codePrefs(c).getString("app_code_hash", null).isNullOrEmpty()

    private fun hashCode(code: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(code.toCharArray(), salt, 120_000, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
           .generateSecret(spec).encoded
    }

    fun setAppCode(c: Context, code: String) {
        val salt = ByteArray(16)
        SecureRandom().nextBytes(salt)
        codePrefs(c).edit()
           .putString("app_code_salt", Base64.encodeToString(salt, Base64.NO_WRAP))
           .putString(
                "app_code_hash",
                Base64.encodeToString(hashCode(code, salt), Base64.NO_WRAP)
            )
           .apply()
    }

    fun verifyAppCode(c: Context, code: String): Boolean {
        val saltB64 = codePrefs(c).getString("app_code_salt", null)?: return false
        val hashB64 = codePrefs(c).getString("app_code_hash", null)?: return false
        return try {
            val salt = Base64.decode(saltB64, Base64.NO_WRAP)
            val expected = Base64.decode(hashB64, Base64.NO_WRAP)
            MessageDigest.isEqual(expected, hashCode(code, salt))
        } catch (e: Exception) {
            false
        }
    }

    fun removeAppCode(c: Context) {
        codePrefs(c).edit()
           .remove("app_code_salt").remove("app_code_hash").apply()
    }

    fun status(c: Context): Status {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return Status.UNSUPPORTED
        val keyguard = c.getSystemService(KeyguardManager::class.java)
        val deviceSecure = keyguard?.isDeviceSecure == true
        val biometric = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                val manager = c.getSystemService(BiometricManager::class.java)
                   ?: return Status.NO_HARDWARE
                when (manager.canAuthenticate(
                    BiometricManager.Authenticators.BIOMETRIC_STRONG
                )) {
                    BiometricManager.BIOMETRIC_SUCCESS -> Status.OK
                    BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ->
                        Status.NONE_ENROLLED
                    BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE ->
                        Status.NO_HARDWARE
                    BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE ->
                        Status.UNAVAILABLE
                    else -> Status.UNAVAILABLE
                }
            }
            else -> {
                @Suppress("DEPRECATION")
                val fm = c.getSystemService(FingerprintManager::class.java)
                when {
                    fm == null ||!fm.isHardwareDetected -> Status.NO_HARDWARE
                   !fm.hasEnrolledFingerprints() -> Status.NONE_ENROLLED
                    else -> Status.OK
                }
            }
        }
        if (biometric!= Status.OK) return biometric
        if (!deviceSecure) return Status.NO_DEVICE_CREDENTIAL
        return Status.OK
    }

    /**
     * Affiche l'invite officielle Android. onSuccess est appelé après
     * empreinte/visage OU code du téléphone. onError reçoit un message
     * simple FR/AR (annulation comprise : l'écran de verrouillage reste).
     */
    fun authenticate(
        activity: Activity,
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            onError(
                I18n.t(
                    activity,
                    "Ton Android est trop ancien pour le verrouillage " +
                        "par empreinte (Android 9 minimum).",
                    "أندرويد الخاص بك قديم جدا لقفل البصمة (أندرويد 9 على الأقل)."
                )
            )
            return
        }
        val executor: Executor = activity.mainExecutor
        val prompt = BiometricPrompt.Builder(activity)
           .setTitle(title)
           .setSubtitle(subtitle)
           .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    setAllowedAuthenticators(
                        BiometricManager.Authenticators.BIOMETRIC_STRONG or
                            BiometricManager.Authenticators.DEVICE_CREDENTIAL
                    )
                } else {
                    @Suppress("DEPRECATION")
                    setDeviceCredentialAllowed(true)
                }
            }
           .build()
        prompt.authenticate(
            CancellationSignal(), executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(
                    result: BiometricPrompt.AuthenticationResult?
                ) {
                    onSuccess()
                }

                override fun onAuthenticationError(
                    errorCode: Int, errString: CharSequence?
                ) {
                    val msg = when (errorCode) {
                        BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED,
                        BiometricPrompt.BIOMETRIC_ERROR_CANCELED ->
                            I18n.t(
                                activity,
                                "Déverrouillage annulé. Tape ton code, ou touche " +
                                    "l'icône empreinte quand tu es prêt.",
                                "تم إلغاء إلغاء القفل. المس «إلغاء القفل» عندما تكون جاهزا."
                            )
                        BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT,
                        BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT ->
                            I18n.t(
                                activity,
                                "Trop d'essais d'empreinte. Utilise le code " +
                                    "de ton téléphone pour entrer.",
                                "محاولات بصمة كثيرة. استخدم رمز هاتفك للدخول."
                            )
                        BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS ->
                            I18n.t(
                                activity,
                                "Aucune empreinte enregistrée sur ce téléphone. " +
                                    "Utilise le code de ton téléphone, puis " +
                                    "ajoute ton empreinte dans les paramètres " +
                                    "Android > Sécurité.",
                                "لا توجد بصمة مسجلة على هذا الهاتف. استخدم رمز " +
                                    "هاتفك، ثم أضف بصمتك في إعدادات أندرويد > الأمان."
                            )
                        else -> I18n.t(
                            activity,
                            "Déverrouillage impossible pour le moment" +
                                (if (errString.isNullOrBlank()) "."
                                else " : $errString") +
                                " Réessaie, ou utilise le code de ton téléphone.",
                            "تعذر إلغاء القفل حاليا. حاول مرة أخرى، أو استخدم رمز هاتفك."
                        )
                    }
                    onError(msg)
                }
            }
        )
    }
}
