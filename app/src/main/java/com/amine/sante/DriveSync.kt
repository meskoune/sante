package com.amine.sante

import android.accounts.Account
import android.accounts.AccountManager
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * Synchronisation automatique Google Drive « comme WhatsApp » (v2.0).
 *
 * Aucune librairie Google en cache : on utilise le sélecteur de compte
 * officiel Android (AccountManager) pour choisir le compte Gmail, puis
 * un jeton OAuth2 limité au scope drive.appdata (dossier privé de
 * l'application dans le Drive de l'utilisateur, invisible dans son Drive normal),
 * et l'API REST Drive en HTTPS. Aucun mot de passe, aucun secret dans
 * le code : Google identifie l'app par le package + l'empreinte SHA-1
 * du certificat, déclarés dans Google Cloud Console.
 */
object DriveSync {
    const val SCOPE = "oauth2:https://www.googleapis.com/auth/drive.appdata"
    private const val FILE_NAME = "sante-backup.json"
    // Ancien nom (avant v3.0.0) : toujours recherché pour ne pas
    // perdre la sauvegarde Drive existante d'un utilisateur installé.
    private const val LEGACY_FILE_NAME = "amine-sante-backup.json"
    private const val API = "https://www.googleapis.com/drive/v3/files"
    private const val UPLOAD_API = "https://www.googleapis.com/upload/drive/v3/files"

    /** Intent du sélecteur de compte Google officiel. */
    fun chooseAccountIntent(): Intent =
        AccountManager.newChooseAccountIntent(
            null, null, arrayOf("com.google"), null, null, null, null
        )

    fun accountFromResult(data: Intent?): String? =
        data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)

    /**
     * Demande un jeton d'accès. Avec une Activity, Android affiche
     * l'écran de consentement Google si besoin. Sans Activity
     * (alarme quotidienne), réussit seulement si déjà autorisé.
     * Le callback est appelé sur le thread principal.
     */
    fun requestToken(
        context: Context,
        activity: Activity?,
        email: String,
        callback: (String?, String?) -> Unit
    ) {
        val am = AccountManager.get(context)
        val account = Account(email, "com.google")
        val handler = Handler(Looper.getMainLooper())
        try {
            am.getAuthToken(
                account, SCOPE, null as Bundle?, activity,
                { future ->
                    try {
                        val result = future.result
                        val token = result.getString(AccountManager.KEY_AUTHTOKEN)
                        val error = result.getString(AccountManager.KEY_ERROR_MESSAGE)
                        handler.post { callback(token, error) }
                    } catch (e: Exception) {
                        handler.post { callback(null, e.message?: e.javaClass.simpleName) }
                    }
                },
                handler
            )
        } catch (e: Exception) {
            callback(null, e.message?: e.javaClass.simpleName)
        }
    }

    fun invalidateToken(context: Context, token: String) {
        try {
            AccountManager.get(context).invalidateAuthToken("com.google", token)
        } catch (e: Exception) {
            // Rien de grave : le prochain jeton sera redemandé.
        }
    }

    fun hashOf(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
           .digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private class HttpResult(val code: Int, val body: String)

    private fun http(
        method: String,
        url: String,
        token: String,
        contentType: String? = null,
        body: ByteArray? = null
    ): HttpResult {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.connectTimeout = 20_000
        conn.readTimeout = 30_000
        if (body!= null) {
            conn.doOutput = true
            if (contentType!= null) conn.setRequestProperty("Content-Type", contentType)
            conn.outputStream.use { it.write(body) }
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.readBytes()?.toString(Charsets.UTF_8)?: ""
        conn.disconnect()
        return HttpResult(code, text)
    }

    private fun findFileId(token: String): String? {
        val q = URLEncoder.encode(
            "(name = '$FILE_NAME' or name = '$LEGACY_FILE_NAME') " +
                "and 'appDataFolder' in parents and trashed = false",
            "UTF-8"
        )
        val r = http("GET", "$API?q=$q&spaces=appDataFolder&fields=files(id,modifiedTime)", token)
        if (r.code == 401) throw SecurityException("401")
        if (r.code!in 200..299) throw IllegalStateException("Drive ${r.code} : ${r.body.take(200)}")
        val files = JSONObject(r.body).optJSONArray("files")
        return if (files!= null && files.length() > 0) {
            files.getJSONObject(0).optString("id").ifEmpty { null }
        } else null
    }

    /** Envoie la sauvegarde JSON dans appDataFolder. Bloquant : thread de fond. */
    fun upload(token: String, json: String) {
        val existingId = findFileId(token)
        if (existingId!= null) {
            val r = http(
                "PATCH", "$UPLOAD_API/$existingId?uploadType=media", token,
                "application/json; charset=UTF-8", json.toByteArray(Charsets.UTF_8)
            )
            if (r.code == 401) throw SecurityException("401")
            if (r.code!in 200..299) {
                throw IllegalStateException("Drive ${r.code} : ${r.body.take(200)}")
            }
            return
        }
        val boundary = "sante_" + System.currentTimeMillis()
        val meta = JSONObject()
           .put("name", FILE_NAME)
           .put("parents", org.json.JSONArray().put("appDataFolder"))
           .toString()
        val payload = buildString {
            append("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n")
            append(meta)
            append("\r\n--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n")
            append(json)
            append("\r\n--$boundary--\r\n")
        }
        val r = http(
            "POST", "$UPLOAD_API?uploadType=multipart", token,
            "multipart/related; boundary=$boundary", payload.toByteArray(Charsets.UTF_8)
        )
        if (r.code == 401) throw SecurityException("401")
        if (r.code!in 200..299) {
            throw IllegalStateException("Drive ${r.code} : ${r.body.take(200)}")
        }
    }

    /** Télécharge la sauvegarde JSON, ou null si aucune. Bloquant. */
    fun download(token: String): String? {
        val id = findFileId(token)?: return null
        val r = http("GET", "$API/$id?alt=media", token)
        if (r.code == 401) throw SecurityException("401")
        if (r.code!in 200..299) {
            throw IllegalStateException("Drive ${r.code} : ${r.body.take(200)}")
        }
        return r.body
    }

    /**
     * Sauvegarde complète : jeton (avec consentement si Activity fournie),
     * envoi, nouvel essai après invalidation si 401.
     * Callback sur le thread principal : (succès, message d'erreur).
     */
    fun backupNow(
        context: Context,
        activity: Activity?,
        callback: (Boolean, String?) -> Unit
    ) {
        val email = Prefs.driveAccount(context)
        if (email.isEmpty()) {
            callback(false, "aucun compte choisi")
            return
        }
        val json = Prefs.exportJson(context)
        fun attempt(retried: Boolean) {
            requestToken(context, activity, email) { token, error ->
                if (token == null) {
                    callback(false, error?: "autorisation refusée")
                    return@requestToken
                }
                Thread {
                    try {
                        upload(token, json)
                        val now = System.currentTimeMillis()
                        Prefs.setDriveSyncLastAt(context, now)
                        Prefs.setDriveBackupLastAt(context, now)
                        Prefs.setDriveSyncHash(context, hashOf(json))
                        Handler(Looper.getMainLooper()).post { callback(true, null) }
                    } catch (e: SecurityException) {
                        invalidateToken(context, token)
                        Handler(Looper.getMainLooper()).post {
                            if (retried) callback(false, "autorisation expirée, réessaie")
                            else attempt(true)
                        }
                    } catch (e: Exception) {
                        Handler(Looper.getMainLooper()).post {
                            callback(false, e.message?: "erreur Drive")
                        }
                    }
                }.start()
            }
        }
        attempt(false)
    }

    /** Restauration : télécharge le JSON, callback (texte ou null, erreur). */
    fun restoreNow(
        context: Context,
        activity: Activity?,
        callback: (String?, String?) -> Unit
    ) {
        val email = Prefs.driveAccount(context)
        if (email.isEmpty()) {
            callback(null, "aucun compte choisi")
            return
        }
        fun attempt(retried: Boolean) {
            requestToken(context, activity, email) { token, error ->
                if (token == null) {
                    callback(null, error?: "autorisation refusée")
                    return@requestToken
                }
                Thread {
                    try {
                        val text = download(token)
                        Handler(Looper.getMainLooper()).post { callback(text, null) }
                    } catch (e: SecurityException) {
                        invalidateToken(context, token)
                        Handler(Looper.getMainLooper()).post {
                            if (retried) callback(null, "autorisation expirée, réessaie")
                            else attempt(true)
                        }
                    } catch (e: Exception) {
                        Handler(Looper.getMainLooper()).post {
                            callback(null, e.message?: "erreur Drive")
                        }
                    }
                }.start()
            }
        }
        attempt(false)
    }

    /**
     * Vérification automatique à l'ouverture / par l'alarme quotidienne.
     * Silencieuse : aucun écran, aucun toast. Fréquences :
     * "daily" = si la dernière synchro date de plus de 24 h ;
     * "change" = si les données ont changé depuis la dernière synchro ;
     * "manual" = jamais automatiquement.
     */
    fun maybeAutoSync(context: Context) {
        val email = Prefs.driveAccount(context)
        if (email.isEmpty()) return
        val freq = Prefs.driveSyncFreq(context)
        val last = Prefs.driveSyncLastAt(context)
        val now = System.currentTimeMillis()
        val due = when (freq) {
            "daily" -> now - last > 24L * 60L * 60L * 1000L
            "change" -> hashOf(Prefs.exportJson(context))!= Prefs.driveSyncHash(context)
            else -> false
        }
        if (!due) return
        backupNow(context, null) { _, _ -> }
    }
}
