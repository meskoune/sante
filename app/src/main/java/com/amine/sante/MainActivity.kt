package com.amine.sante

import android.Manifest
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import java.io.File
import java.io.FileOutputStream
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date

class MainActivity : ComponentActivity(), SensorEventListener {

    // Voie officielle Health Connect : launcher enregistré avant onCreate.
    // Au retour de l'écran d'autorisation, on relit les pas.
    private val healthPermissionLauncher = registerForActivityResult(
        PermissionController.createRequestPermissionResultContract()
    ) {
        refreshHealthSteps()
        if (pendingScaleSync) {
            pendingScaleSync = false
            syncScale()
        }
        if (pendingWatchSync) {
            pendingWatchSync = false
            syncWatch()
        }
        if (pendingBpSync) {
            pendingBpSync = false
            extras23.syncBpFromHealthConnect()
        }
    }

    // Sauvegarde : export / import JSON via le sélecteur de fichiers Android.
    // Les boutons Google Drive utilisent le même sélecteur système (SAF) :
    // L'utilisateur choisit lui-même Google Drive et son dossier, sans compte dans l'app.
    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument()
    ) { uri -> if (uri!= null) writeBackup(uri, drive = false) }
    private val driveExportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument()
    ) { uri -> if (uri!= null) writeBackup(uri, drive = true) }
    private var pendingImportText: String? = null
    private val importLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri!= null) readBackup(uri, drive = false) }
    private val driveImportLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri!= null) readBackup(uri, drive = true) }

    // v2.0 : sélecteur de compte Google officiel pour la synchro Drive auto.
    private val chooseAccountLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val email = DriveSync.accountFromResult(result.data)
        if (email!= null) {
            Prefs.setDriveAccount(this, email)
            refreshDriveAutoStatus()
            Toast.makeText(
                this,
                t("Compte choisi : $email. Première synchronisation…",
                    "تم اختيار الحساب: $email. أول مزامنة…"),
                Toast.LENGTH_LONG
            ).show()
            driveSyncNowUi()
        }
    }

    // Photo de profil : sélecteur Android, copie locale dans l'app.
    private val photoLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri -> if (uri!= null) saveProfilePhoto(uri) }

    // v2.3 : repas (photo), commande vocale, marche GPS, tension.
    val extras23 = Extras23(this)
    private var pendingBpSync = false
    private val mealPhotoLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri -> if (uri!= null) extras23.onMealPhotoUri(uri) }
    private val mealCameraLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicturePreview()
    ) { bmp -> extras23.onMealPhotoBitmap(bmp) }
    private val voiceLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val spoken = result.data
           ?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)
           ?.firstOrNull()
        if (!spoken.isNullOrBlank()) extras23.onVoiceResult(spoken)
    }
    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        extras23.onLocationPermission(granted)
        extras26.onLocationPermission(granted)
    }

    // v2.5 : photos de progression + export Excel (CSV français).
    val extras25 = Extras25(this)
    private val progressPhotoLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri -> if (uri!= null) extras25.onProgressPhotoUri(uri) }
    private val csvExportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument()
    ) { uri ->
        if (uri!= null) {
            try {
                contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(extras25.buildCsv().toByteArray(Charsets.UTF_8))
                }
                Toast.makeText(
                    this,
                    t("Fichier Excel enregistré.",
                        "تم حفظ ملف Excel."),
                    Toast.LENGTH_LONG
                ).show()
            } catch (e: Exception) {
                Toast.makeText(
                    this,
                    t("Export Excel impossible : ${e.message}",
                        "تعذر تصدير Excel: ${e.message}"),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }
    // v2.6 : cinquième liste (sans le profil famille refusé).
    val extras26 = Extras26(this)
    // v2.9.5 : les 5 idées d'une vidéo partagée.
    val extras295 = Extras295(this)
    // v2.9.6 : calories et macros en douceur.
    val extras296 = Extras296(this)
    // v2.9.7 : défi 32 jours avant le Ramadan, en douceur.
    val extras297 = Extras297(this)
    // v2.9.8 : jeûne intermittent progressif 14/15/16 h.
    val extras298 = Extras298(this)
    // v2.9.9 : interface Essentiel + 4 thèmes.
    val extras299 = Extras299(this)
    // v3.1.0 : défi doux 14 jours (GIF + compteur caméra).
    val extras310 = Extras310(this)

    fun launchProgressPhoto() = progressPhotoLauncher.launch("image/*")
    fun launchCsvExport() =
        csvExportLauncher.launch("sante-excel-${Prefs.todayKey()}.csv")

    fun launchMealPhoto() = mealPhotoLauncher.launch("image/*")
    fun launchMealCamera() = mealCameraLauncher.launch(null)
    fun launchVoice() = voiceLauncher.launch(extras23.voiceIntent())
    fun launchLocationPermission() =
        locationPermissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
    fun refreshAllPublic() = refreshAll()
    fun applyThemePublic() = applyTheme()

    /** v2.9.5 : « J'ai bu » depuis les cartes de l'accueil. */
    fun addWaterGlassPublic() {
        val total = Prefs.addWater(this, 1)
        StepsWidgetProvider.updateAll(this)
        refreshAll()
        Toast.makeText(this, t(
            "💧 Verre enregistré! Total aujourd'hui : $total.",
            "💧 تم تسجيل الكأس! مجموع اليوم: $total."
        ), Toast.LENGTH_LONG).show()
    }

    /** v2.9.5 : ouvrir l'onglet Activité sur une carte précise. */
    fun showActivityCard(view: View?) {
        // v2.9.9 : en Essentiel, ouvrir la section de la carte visée.
        extras299.revealCard(view)
        selectTab("activity")
        view?.post {
            view.requestRectangleOnScreen(
                android.graphics.Rect(0, 0, view.width, view.height), false
            )
        }
    }

    /** v2.9.5 : revenir à l'accueil sur une carte précise. */
    fun showHomeCard(view: View?) {
        selectTab("home")
        view?.post {
            view.requestRectangleOnScreen(
                android.graphics.Rect(0, 0, view.width, view.height), false
            )
        }
    }

    /** v2.9.9 : ouvrir Profil sur une carte précise (sections Essentiel). */
    fun showProfileCard(view: View?) {
        selectTab("profile")
        view?.post {
            view.requestRectangleOnScreen(
                android.graphics.Rect(0, 0, view.width, view.height), false
            )
        }
    }

    fun currentTabPublic(): String = currentTab

    /** v2.9.5 : partage Android d'un texte (réussite). */
    fun shareTextPublic(text: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        startActivity(
            Intent.createChooser(
                intent, t("Partager ma réussite", "مشاركة نجاحي")
            )
        )
    }

    /** v2.3 : demande l'autorisation tension puis synchronise Santé Connect. */
    fun requestBpSync() {
        if (!HealthSteps.isAvailable(this)) {
            extras23.syncBpFromHealthConnect()
            return
        }
        try {
            pendingBpSync = true
            healthPermissionLauncher.launch(HealthSteps.permissions)
        } catch (e: Exception) {
            pendingBpSync = false
            extras23.syncBpFromHealthConnect()
        }
    }

    private fun saveProfilePhoto(uri: Uri) {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            var sample = 1
            while (bounds.outWidth / sample > 1024 || bounds.outHeight / sample > 1024) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }?: throw IllegalStateException("image illisible")
            val side = minOf(bmp.width, bmp.height)
            val square = Bitmap.createBitmap(
                bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side
            )
            val scaled = if (side > 512) {
                Bitmap.createScaledBitmap(square, 512, 512, true)
            } else square
            FileOutputStream(ProfilePhotoView.photoFile(this)).use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 88, out)
            }
            refreshProfilePhoto()
            Toast.makeText(
                this,
                t("Photo de profil enregistrée.", "تم حفظ صورة الملف الشخصي."),
                Toast.LENGTH_SHORT
            ).show()
        } catch (e: Exception) {
            Toast.makeText(
                this,
                t("Photo impossible à lire : ${e.message}", "تعذرت قراءة الصورة: ${e.message}"),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun refreshProfilePhoto() {
        findViewById<ProfilePhotoView>(R.id.profilePhoto)?.reload()
        findViewById<ProfilePhotoView>(R.id.profilePhotoBig)?.reload()
    }

    // --- v2.5 : écran de verrouillage par empreinte ---
    /** Écran plein, aux couleurs du thème, sans aucune donnée santé. */
    private fun showLockScreen() {
        if (lockOverlay!= null) return
        val p = AppTheme.current(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER
            isClickable = true
            isFocusable = true
            background = gradient(p.headerTop, p.headerBottom, 0f)
            setPadding(dp(32), dp(32), dp(32), dp(32))
        }
        val photo = ProfilePhotoView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(110), dp(110))
            setPalette(p)
            reload()
        }
        root.addView(photo)
        root.addView(TextView(this).apply {
            text = t("Santé", "صحة")
            textSize = 30f
            setTextColor(p.headerText)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = android.view.Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(18) }
        })
        root.addView(TextView(this).apply {
            text = t(
                "Application verrouillée.\nTape ton code, ou touche " +
                    "l'icône empreinte quand tu es prêt.",
                "التطبيق مقفل.\nاكتب رمزك، أو المس أيقونة البصمة عندما تكون جاهزا."
            )
            textSize = 17f
            setTextColor(p.headerText)
            gravity = android.view.Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        })
        val error = TextView(this).apply {
            text = ""
            textSize = 15f
            setTextColor(p.headerText)
            gravity = android.view.Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
        }
        lockErrorText = error
        root.addView(error)
        // v2.9.4 : choix code OU empreinte. L'empreinte ne se lance
        // plus toute seule (main mouillée, autre personne) : L'utilisateur
        // touche l'icône quand il veut.
        val hasCode = AppLock.hasAppCode(this)
        val codeField = EditText(this).apply {
            hint = if (hasCode) t(
                "Ton code de l'application", "رمز التطبيق الخاص بك"
            ) else t(
                "Pas de code d'application : utilise l'empreinte ou le code du téléphone",
                "لا يوجد رمز للتطبيق: استخدم البصمة أو رمز الهاتف"
            )
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            gravity = android.view.Gravity.CENTER
            textSize = 20f
            setTextColor(p.headerText)
            setHintTextColor(p.headerText)
            background = gradient(
                android.graphics.Color.argb(48, 255, 255, 255),
                android.graphics.Color.argb(48, 255, 255, 255), 18f
            )
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(20) }
        }
        root.addView(codeField)
        root.addView(Button(this).apply {
            text = t("Déverrouiller", "إلغاء القفل")
            isAllCaps = false
            textSize = 18f
            background = gradient(p.accent, p.accent2, 24f)
            setTextColor(p.onAccent)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(60)
            ).apply { topMargin = dp(14) }
            setOnClickListener {
                if (!AppLock.hasAppCode(this@MainActivity)) {
                    // Aucun code d'app : invite système (empreinte ou
                    // code du téléphone).
                    promptUnlock()
                } else if (AppLock.verifyAppCode(
                        this@MainActivity, codeField.text.toString().trim()
                    )
                ) {
                    codeField.setText("")
                    unlockSuccess()
                } else {
                    lockCodeAttempts++
                    codeField.setText("")
                    lockErrorText?.text = if (lockCodeAttempts >= 5) t(
                        "Code incorrect. Touche l'icône empreinte, ou " +
                            "utilise le code de ton téléphone.",
                        "الرمز غير صحيح. المس أيقونة البصمة، أو استخدم رمز هاتفك."
                    ) else t(
                        "Code incorrect, réessaie.",
                        "الرمز غير صحيح، حاول مرة أخرى."
                    )
                }
            }
        })
        // Grande icône empreinte, seulement au toucher.
        val fpBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER
            isClickable = true
            isFocusable = true
            contentDescription = t(
                "Utiliser mon empreinte", "استخدام بصمتي"
            )
            background = gradient(
                android.graphics.Color.argb(40, 255, 255, 255),
                android.graphics.Color.argb(40, 255, 255, 255), 24f
            )
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
            setOnClickListener { promptUnlock() }
        }
        fpBox.addView(IconBadgeView(this).apply {
            tag = "icon:fingerprint"
            layoutParams = LinearLayout.LayoutParams(dp(84), dp(84))
            setPalette(p)
            setHeaderMode(true)
        })
        fpBox.addView(TextView(this).apply {
            text = t("Utiliser mon empreinte", "استخدام بصمتي")
            textSize = 17f
            setTextColor(p.headerText)
            gravity = android.view.Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        })
        root.addView(fpBox)
        // v2.6 : carte d'urgence sur l'écran verrouillé, seulement si
        // L'utilisateur l'a activée ET autorisée séparément pour cet écran.
        if (Data26.emergencyEnabled(this) && Data26.emergencyOnLock(this)) {
            val emergText = TextView(this).apply {
                text = ""
                textSize = 16f
                setTextColor(Color.WHITE)
                gravity = android.view.Gravity.CENTER
                visibility = View.GONE
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(14) }
            }
            root.addView(Button(this).apply {
                text = t("🚑 Urgence", "🚑 طوارئ")
                isAllCaps = false
                textSize = 17f
                background = gradient(
                    Color.parseColor("#DC2626"), Color.parseColor("#991B1B"), 24f
                )
                setTextColor(Color.WHITE)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(56)
                ).apply { topMargin = dp(16) }
                setOnClickListener {
                    emergText.text = Data26.emergencyText(this@MainActivity)
                    emergText.visibility =
                        if (emergText.visibility == View.VISIBLE) View.GONE
                        else View.VISIBLE
                }
            })
            root.addView(emergText)
            val phone = Data26.getStr(this, "v26_emerg_phone")
            if (phone.isNotBlank()) {
                root.addView(Button(this).apply {
                    text = t("📞 Appeler le contact d'urgence",
                        "📞 الاتصال بجهة الطوارئ")
                    isAllCaps = false
                    textSize = 16f
                    background = gradient(p.accent, p.accent2, 24f)
                    setTextColor(p.onAccent)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(52)
                    ).apply { topMargin = dp(10) }
                    setOnClickListener {
                        try {
                            startActivity(Intent(
                                Intent.ACTION_DIAL,
                                android.net.Uri.parse("tel:$phone")
                            ))
                        } catch (e: Exception) { /* pas d'app téléphone */ }
                    }
                })
            }
        }
        val content = findViewById<android.view.ViewGroup>(android.R.id.content)
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            background = gradient(p.headerTop, p.headerBottom, 0f)
            addView(
                root,
                android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }
        content.addView(
            scroll,
            android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        lockOverlay = scroll
    }

    private fun hideLockScreen() {
        val overlay = lockOverlay?: return
        (overlay.parent as? ViewGroup)?.removeView(overlay)
        lockOverlay = null
        lockErrorText = null
    }

    private fun unlockSuccess() {
        lockPromptInFlight = false
        lockCodeAttempts = 0
        unlockedThisSession = true
        backgroundAtMillis = 0L
        hideLockScreen()
        resumeTasks()
        pendingShortcut?.let { pendingShortcut = null; runShortcut(it) }
    }

    private fun promptUnlock() {
        if (lockPromptInFlight) return
        lockPromptInFlight = true
        AppLock.authenticate(
            this,
            t("Déverrouiller Santé", "إلغاء قفل صحة"),
            t(
                "Empreinte digitale, visage ou code du téléphone",
                "بصمة الإصبع أو الوجه أو رمز الهاتف"
            ),
            onSuccess = { unlockSuccess() },
            onError = { message ->
                lockPromptInFlight = false
                lockErrorText?.text = message
            }
        )
    }

    /** État affiché dans la carte Sécurité (Profil). */
    private fun refreshSecurityUi() {
        val switch = findViewById<Switch>(R.id.switchBiometricLock)?: return
        securityUiUpdating = true
        switch.isChecked = Prefs.biometricLockEnabled(this)
        findViewById<Switch>(R.id.switchAutoFingerprint)?.isChecked =
            Prefs.autoFingerprintEnabled(this)
        securityUiUpdating = false
        findViewById<TextView>(R.id.txtAppCodeStatus)?.text =
            if (AppLock.hasAppCode(this)) t(
                "✓ Code de l'application défini : à l'ouverture, tu " +
                    "pourras taper ce code au lieu de l'empreinte " +
                    "(main mouillée, par exemple). Il est stocké haché " +
                    "sur ce téléphone, jamais dans les sauvegardes.",
                "✓ رمز التطبيق محدد: عند الفتح، يمكنك كتابة هذا الرمز " +
                    "بدلا من البصمة (يد مبللة مثلا). يُحفظ مشفرا على " +
                    "هذا الهاتف، ولا يدخل أبدا في النسخ الاحتياطية."
            ) else t(
                "Aucun code d'application pour le moment. Définis-en " +
                    "un (4 à 8 chiffres) pour pouvoir entrer en le " +
                    "tapant, sans empreinte.",
                "لا يوجد رمز للتطبيق حاليا. حدد واحدا (4 إلى 8 أرقام) " +
                    "لتتمكن من الدخول بكتابته، دون بصمة."
            )
        findViewById<Button>(R.id.btnSetAppCode)?.text =
            if (AppLock.hasAppCode(this)) t(
                "Changer mon code de l'application",
                "تغيير رمز التطبيق الخاص بي"
            ) else t(
                "Définir mon code de l'application",
                "تحديد رمز التطبيق الخاص بي"
            )
        findViewById<Button>(R.id.btnRemoveAppCode)?.visibility =
            if (AppLock.hasAppCode(this)) View.VISIBLE else View.GONE
        val statusText = findViewById<TextView>(R.id.txtSecurityStatus)
           ?: return
        statusText.text = when {
            Prefs.biometricLockEnabled(this) -> t(
                "✓ Verrouillage activé : à chaque ouverture, tape ton " +
                    "code ou touche l'icône empreinte. Reverrouillage " +
                    "après plus d'1 minute en arrière-plan. " +
                    "Les notifications restent simples, sans chiffres. " +
                    "Les captures d'écran restent toujours autorisées.",
                "✓ القفل مفعّل: تُطلب البصمة عند كل فتح، وبعد أكثر من " +
                    "دقيقة في الخلفية. الإشعارات بسيطة دون أرقام. لقطات " +
                    "الشاشة مسموحة دائما."
            )
            AppLock.status(this) == AppLock.Status.OK -> t(
                "Ton empreinte est bien enregistrée sur ce téléphone. " +
                    "Active l'interrupteur pour verrouiller l'application.",
                "بصمتك مسجلة على هذا الهاتف. فعّل المفتاح لقفل التطبيق."
            )
            AppLock.status(this) == AppLock.Status.NONE_ENROLLED -> t(
                "⚠️ Aucune empreinte enregistrée sur ce téléphone. " +
                    "Ajoute d'abord ton empreinte dans les paramètres " +
                    "Android > Sécurité > Empreinte digitale, puis " +
                    "reviens ici.",
                "⚠️ لا توجد بصمة مسجلة على هذا الهاتف. أضف بصمتك أولا " +
                    "في إعدادات أندرويد > الأمان > بصمة الإصبع، ثم عد هنا."
            )
            AppLock.status(this) == AppLock.Status.NO_DEVICE_CREDENTIAL -> t(
                "⚠️ Ton téléphone n'a pas de code de verrouillage. " +
                    "Crée d'abord un code PIN ou un schéma dans les " +
                    "paramètres Android > Sécurité : il servira de " +
                    "secours si l'empreinte ne marche pas.",
                "⚠️ هاتفك ليس له رمز قفل. أنشئ أولا رمز PIN أو نمطا في " +
                    "إعدادات أندرويد > الأمان: سيكون البديل إذا لم تعمل البصمة."
            )
            AppLock.status(this) == AppLock.Status.NO_HARDWARE -> t(
                "Ce téléphone n'a pas de capteur d'empreinte utilisable.",
                "هذا الهاتف ليس له مستشعر بصمة قابل للاستخدام."
            )
            AppLock.status(this) == AppLock.Status.UNSUPPORTED -> t(
                "Ton Android est trop ancien pour ce verrouillage " +
                    "(Android 9 minimum).",
                "أندرويد الخاص بك قديم جدا لهذا القفل (أندرويد 9 على الأقل)."
            )
            else -> t(
                "La biométrie est temporairement indisponible. " +
                    "Réessaie dans un moment.",
                "القياسات الحيوية غير متاحة مؤقتا. حاول بعد قليل."
            )
        }
    }

    // --- Navigation du bas : Accueil / Activité / Profil (v1.9) ---
    private var currentTab = "home"

    // --- v2.5 : verrouillage par empreinte digitale ---
    private var unlockedThisSession = false
    private var lockOverlay: View? = null
    private var lockErrorText: TextView? = null
    private var lockPromptInFlight = false
    private var lockCodeAttempts = 0
    private var backgroundAtMillis = 0L
    private var securityUiUpdating = false
    private var pendingShortcut: String? = null

    /** v2.6 : raccourcis d'écran d'accueil (appui long sur l'icône). */
    private fun handleShortcut(intent: Intent?) {
        val shortcut = intent?.getStringExtra("shortcut")?: return
        if (Prefs.biometricLockEnabled(this) &&!unlockedThisSession) {
            // Rien avant le déverrouillage par empreinte.
            pendingShortcut = shortcut
            return
        }
        runShortcut(shortcut)
    }

    private fun runShortcut(shortcut: String) {
        when (shortcut) {
            "water" -> {
                val total = Prefs.addWater(this, 1)
                StepsWidgetProvider.updateAll(this)
                refreshAll()
                Toast.makeText(this, t(
                    "💧 Verre enregistré! Total aujourd'hui : $total.",
                    "💧 تم تسجيل الكأس! مجموع اليوم: $total."
                ), Toast.LENGTH_LONG).show()
            }
            "weight" -> {
                selectTab("home")
                revealHomeCard("weight")
                if (::editWeight.isInitialized) editWeight.requestFocus()
            }
            "meal" -> {
                extras299.prepareSection("manger")
                selectTab("activity")
                extras23.focusMealInput()
                Toast.makeText(this, t(
                    "🍽️ Note ton repas dans le journal ci-dessous.",
                    "🍽️ سجّل وجبتك في اليوميات أسفله."
                ), Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShortcut(intent)
    }

    private fun selectTab(tab: String) {
        currentTab = tab
        val content = findViewById<android.widget.ScrollView>(R.id.rootScroll)
           .getChildAt(0) as ViewGroup
        for (i in 0 until content.childCount) {
            val child = content.getChildAt(i)
            val tag = child.tag as? String?: continue
            val childTab = when {
                tag.startsWith("card:") -> tag.substringAfter("card:")
                tag.startsWith("tab:") -> tag.substringAfter("tab:")
                else -> continue
            }
            child.visibility = if (childTab == tab) View.VISIBLE else View.GONE
        }
        val p = AppTheme.current(this)
        val tabs = listOf(
            Triple(R.id.tabHomeIcon, R.id.tabHomeLabel, "home"),
            Triple(R.id.tabActivityIcon, R.id.tabActivityLabel, "activity"),
            Triple(R.id.tabProfileIcon, R.id.tabProfileLabel, "profile")
        )
        for ((iconId, labelId, key) in tabs) {
            val icon = findViewById<IconBadgeView>(iconId)
            icon.setPlain(true)
            icon.setPalette(p)
            icon.setActive(key == tab)
            findViewById<TextView>(labelId).setTextColor(
                if (key == tab) p.accent else p.soft
            )
        }
        // v2.9.9 : Essentiel a ses propres titres sur Accueil et
        // Activité ; l'en-tête classique reste sur Profil.
        findViewById<View>(R.id.headerBox)?.visibility =
            if (Prefs.interfaceLayout(this) == "essentiel" && tab!= "profile")
                View.GONE else View.VISIBLE
        if (tab == "home") applyInterfaceVisibility()
        refreshProfileSetup()
        if (tab == "activity") {
            extras299.applyActivity()
            extras310.onAppResume()
        } else {
            extras310.closeCamera()
        }
        findViewById<android.widget.ScrollView>(R.id.rootScroll).scrollTo(0, 0)
    }

    // --- Interfaces d'accueil v2.1 : grille / anneaux / journal / minimal ---
    private val revealedHomeCards = mutableSetOf<String>()

    private fun homeCardIds(): Map<String, Int> = mapOf(
        "steps" to R.id.cardSteps, "water" to R.id.cardWater,
        "stop" to R.id.cardStop, "weight" to R.id.cardWeight,
        "watch" to R.id.cardWatch
    )

    private fun applyInterfaceVisibility() {
        val layout = Prefs.interfaceLayout(this)
        findViewById<View>(R.id.interfaceHome)?.visibility = View.VISIBLE
        if (layout == "essentiel") {
            // v2.9.9 : accueil simplifié seul ; cartes classiques
            // masquées sauf révélation ponctuelle, ressenti v2.9.5
            // révélé seul depuis l'entrée « Comment je me sens? ».
            for ((key, id) in homeCardIds()) {
                findViewById<View>(id)?.visibility =
                    if (key == extras299.revealedClassic)
                        View.VISIBLE else View.GONE
            }
            val feelingBox = findViewById<LinearLayout>(R.id.extras295Home)
            if (feelingBox!= null) {
                feelingBox.visibility =
                    if (extras299.feelingVisible) View.VISIBLE else View.GONE
                for (i in 0 until feelingBox.childCount) {
                    feelingBox.getChildAt(i).visibility =
                        if (i == 0) View.VISIBLE else View.GONE
                }
            }
            return
        }
        val feelingBox = findViewById<LinearLayout>(R.id.extras295Home)
        if (feelingBox!= null) {
            feelingBox.visibility = View.VISIBLE
            for (i in 0 until feelingBox.childCount) {
                feelingBox.getChildAt(i).visibility = View.VISIBLE
            }
        }
        for ((key, id) in homeCardIds()) {
            findViewById<View>(id)?.visibility =
                if (layout == "grille" || key in revealedHomeCards)
                    View.VISIBLE else View.GONE
        }
    }

    private fun revealHomeCard(key: String) {
        if (Prefs.interfaceLayout(this) == "essentiel")
            extras299.revealedClassic = key
        revealedHomeCards.add(key)
        applyInterfaceVisibility()
        val id = homeCardIds()[key]?: return
        val card = findViewById<View>(id)
        card.post {
            findViewById<android.widget.ScrollView>(R.id.rootScroll)
               .smoothScrollTo(0, card.top)
        }
    }

    private fun setInterfaceChoice(key: String) {
        // Revenir à une interface classique quitte le modèle dashboard
        // (palette comprise) pour garder un ensemble cohérent.
        if (AppTheme.isDashboard(Prefs.theme(this)) ||
            AppTheme.isEssentiel(Prefs.theme(this))
        ) Prefs.setTheme(this, "vert")
        extras299.onExit()
        Prefs.setInterfaceLayout(this, key)
        revealedHomeCards.clear()
        renderInterfaceHome()
        applyTheme()
        selectTab("home")
        refreshAll()
    }

    /** v2.9.9 : Essentiel + palette mémorisée (Nuit Premium Or défaut). */
    private fun setEssentielChoice() {
        Prefs.setInterfaceLayout(this, "essentiel")
        Prefs.setTheme(this, Prefs.essentielTheme(this))
        extras299.onEnter()
        revealedHomeCards.clear()
        renderInterfaceHome()
        applyTheme()
        selectTab("home")
        refreshAll()
    }

    /** v2.9.9 : toucher une palette Essentiel l'applique tout de suite. */
    private fun setEssentielPalette(key: String) {
        Prefs.setEssentielTheme(this, key)
        Prefs.setInterfaceLayout(this, "essentiel")
        Prefs.setTheme(this, key)
        extras299.onEnter()
        revealedHomeCards.clear()
        renderInterfaceHome()
        applyTheme()
        selectTab("home")
        refreshAll()
    }

    /** v2.7 : un dashboard = palette + mise en page, appliqués ensemble. */
    private fun setDashboardChoice(key: String) {
        extras299.onExit()
        Prefs.setTheme(this, key)
        Prefs.setInterfaceLayout(this, key)
        revealedHomeCards.clear()
        renderInterfaceHome()
        applyTheme()
        selectTab("home")
        refreshAll()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun ifaceText(
        text: String, sizeSp: Float, color: Int, bold: Boolean = false
    ): TextView = TextView(this).apply {
        this.text = text; textSize = sizeSp; setTextColor(color)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    }

    private fun ifaceCard(p: Palette): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(p.card, p.cardStroke, 28f)
        elevation = 4f * resources.displayMetrics.density
        setPadding(dp(18), dp(18), dp(18), dp(18))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(14) }
    }

    private fun ifaceButton(text: String, p: Palette, action: () -> Unit): Button =
        Button(this).apply {
            this.text = text; isAllCaps = false
            background = gradient(p.accent, p.accent2, 24f)
            setTextColor(p.onAccent); textSize = 17f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(56)
            ).apply { bottomMargin = dp(14) }
            setOnClickListener { action() }
        }

    private fun renderInterfaceHome() {
        val container = findViewById<LinearLayout>(R.id.interfaceHome)?: return
        val p = AppTheme.current(this)
        val layout = Prefs.interfaceLayout(this)
        container.removeAllViews()
        val steps = Prefs.stepsTodayBest(this).coerceAtLeast(0)
        val goal = Prefs.effectiveStepGoal(this).coerceAtLeast(1)
        val water = Prefs.waterCountToday(this)
        val weight = Prefs.weightEntries(this).lastOrNull()?.second
        val startW = Prefs.startWeightKg(this)
        val targetW = Prefs.targetWeightKg(this)
        val weightFrac = ProfileLogic.routeFraction(weight, startW, targetW)
        val stepsText = "%,d".format(steps).replace(',', ' ')
        val goalText = "%,d".format(goal).replace(',', ' ')
        val weightText = weight?.let { formatKg(it) } ?: "—"
        val targetText = targetW?.let { formatKg(it) }
        val weightLineFr = when {
            weight != null && targetText != null ->
                "$weightText kg → $targetText kg"
            weight != null -> "$weightText kg"
            else -> "— kg"
        }
        val weightLineAr = when {
            weight != null && targetText != null ->
                "$weightText كلغ ← $targetText كلغ"
            weight != null -> "$weightText كلغ"
            else -> "— كلغ"
        }
        val objectiveFr = if (targetText != null)
            "Objectif $targetText kg" else "Objectif à configurer"
        val objectiveAr = if (targetText != null)
            "الهدف $targetText كلغ" else "حدّد هدفك"
        fun syncAll() {
            btnHealthConnect.performClick()
        }
        if (layout == "essentiel") {
            extras299.renderHome(container, p)
            if (currentTab == "home") applyInterfaceVisibility()
            return
        }
        if (AppTheme.isDashboard(layout)) {
            renderDashboard(container, p, layout, steps, goal, water,
                weight) { syncAll() }
            if (currentTab == "home") applyInterfaceVisibility()
            return
        }
        when (layout) {
            "anneaux" -> {
                val card = ifaceCard(p)
                card.addView(ifaceText(
                    t("Mes anneaux du jour", "حلقات يومي"), 20f, p.text, true))
                val rings = TripleRingsView(this).apply {
                    setColors(p)
                    setData(steps.toFloat() / goal, water / 15f, weightFrac)
                    layoutParams = LinearLayout.LayoutParams(dp(260), dp(260))
                       .apply { gravity = android.view.Gravity.CENTER_HORIZONTAL
                            topMargin = dp(10); bottomMargin = dp(10) }
                }
                card.addView(rings)
                val rows = listOf(
                    Triple("steps", t("Pas", "الخطوات"),
                        "$stepsText / $goalText"),
                    Triple("water", t("Eau", "الماء"),
                        t("$water verres", "$water كأس")),
                    Triple("weight", t("Poids", "الوزن"),
                        t(weightLineFr, weightLineAr))
                )
                for ((key, label, value) in rows) {
                    val row = ifaceText("$label : $value  ›", 18f, p.text, true)
                    row.setPadding(0, dp(10), 0, dp(10))
                    row.isClickable = true; row.isFocusable = true
                    row.setOnClickListener { revealHomeCard(key) }
                    card.addView(row)
                }
                container.addView(card)
                container.addView(ifaceButton(
                    t("Synchroniser", "مزامنة"), p) { syncAll() })
            }
            "journal" -> {
                val card = ifaceCard(p)
                card.addView(ifaceText(
                    t("Journal du jour", "يوميات اليوم"), 20f, p.text, true))
                val now = Calendar.getInstance()
                val nowMin = now.get(Calendar.HOUR_OF_DAY) * 60 +
                    now.get(Calendar.MINUTE)
                fun hm(h: Int, m: Int) = "%02d:%02d".format(h, m)
                val weighedToday = Prefs.weightEntries(this)
                   .any { it.first == Prefs.todayKey() }
                data class Entry(
                    val time: String, val title: String, val detail: String,
                    val done: Boolean, val key: String
                )
                val entries = listOf(
                    Entry(hm(Prefs.weighHour(this), Prefs.weighMinute(this)),
                        t("Pesée du matin", "وزن الصباح"),
                        t("$weightText kg • $objectiveFr",
                            "$weightText كلغ • $objectiveAr"),
                        weighedToday, "weight"),
                    Entry(hm(Prefs.waterStartHour(this), Prefs.waterStartMinute(this)),
                        t("Rappels d'eau", "تنبيهات الماء"),
                        t("$water verres aujourd'hui", "$water كأس اليوم"),
                        water > 0, "water"),
                    Entry(hm(13, 15),
                        t("Objectif pas", "هدف الخطوات"),
                        "$stepsText / $goalText",
                        steps >= goal, "steps"),
                    Entry(hm(16, 0),
                        t("Pause hydratation", "استراحة الترطيب"),
                        t("Bois un verre d'eau", "اشرب كأس ماء"),
                        nowMin >= 16 * 60 && water > 0, "water"),
                    Entry(hm(Prefs.stopHour(this), Prefs.stopMinute(this)),
                        t("Arrêt des repas", "التوقف عن الأكل"),
                        t("Dernier repas du jour", "آخر وجبة في اليوم"),
                        nowMin >= Prefs.stopHour(this) * 60 +
                            Prefs.stopMinute(this), "stop")
                )
                for (e in entries) {
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(0, dp(12), 0, dp(12))
                        isClickable = true; isFocusable = true
                        setOnClickListener { revealHomeCard(e.key) }
                    }
                    val timeView = ifaceText(e.time, 15f, p.soft, true).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(58),
                            LinearLayout.LayoutParams.WRAP_CONTENT)
                    }
                    val mid = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    mid.addView(ifaceText(e.title, 18f, p.text, true))
                    mid.addView(ifaceText(e.detail, 15f, p.soft))
                    val mark = ifaceText(
                        if (e.done) "✓" else "○", 22f,
                        if (e.done) p.accent else p.soft, true
                    ).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(36),
                            LinearLayout.LayoutParams.WRAP_CONTENT)
                        gravity = android.view.Gravity.CENTER
                    }
                    row.addView(timeView); row.addView(mid); row.addView(mark)
                    card.addView(row)
                }
                container.addView(card)
                container.addView(ifaceButton(
                    t("Synchroniser", "مزامنة"), p) { syncAll() })
            }
            "minimal" -> {
                fun section(
                    label: String, big: String, detail: String, key: String
                ) {
                    val box = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(4), dp(18), dp(4), dp(18))
                        isClickable = true; isFocusable = true
                        setOnClickListener { revealHomeCard(key) }
                    }
                    box.addView(ifaceText(label.uppercase(), 14f, p.soft, true))
                    box.addView(ifaceText(big, 44f, p.text, true))
                    box.addView(ifaceText(detail, 16f, p.soft))
                    container.addView(box)
                    container.addView(View(this).apply {
                        setBackgroundColor(p.cardStroke)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
                    })
                }
                section(t("Pas", "الخطوات"),
                    t("$stepsText pas", "$stepsText خطوة"),
                    t("Objectif $goalText", "الهدف $goalText"), "steps")
                section(t("Eau", "الماء"),
                    t("$water verres", "$water كأس"),
                    t("Touche pour ajouter un verre",
                        "المس لإضافة كأس"), "water")
                section(t("Poids", "الوزن"),
                    t(weightLineFr, weightLineAr),
                    if (startW != null && targetW != null) t(
                        "Objectif -${formatKg(startW - targetW)} kg",
                        "الهدف -${formatKg(startW - targetW)} كلغ"
                    ) else t("Objectif à configurer", "حدّد هدفك"), "weight")
                val spacer = View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(14))
                }
                container.addView(spacer)
                container.addView(ifaceButton(
                    t("Synchroniser", "مزامنة"), p) { syncAll() })
            }
            else -> { // grille moderne (défaut)
                val card = ifaceCard(p)
                val topRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                }
                val left = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                left.addView(ifaceText(t("Pas", "الخطوات"), 16f, p.soft))
                left.addView(ifaceText(
                    t("$stepsText pas", "$stepsText خطوة"), 36f, p.text, true))
                left.addView(ifaceText(
                    t("Objectif : $goalText", "الهدف: $goalText"), 16f, p.soft))
                val ring = StepsRingView(this).apply {
                    setColors(p); setData(steps, goal)
                    layoutParams = LinearLayout.LayoutParams(dp(112), dp(112))
                }
                topRow.addView(left); topRow.addView(ring)
                card.addView(topRow)
                card.isClickable = true; card.isFocusable = true
                card.setOnClickListener { revealHomeCard("steps") }
                container.addView(card)
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT)
                }
                val waterCard = ifaceCard(p).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                       .apply { marginEnd = dp(7); bottomMargin = dp(14) }
                    isClickable = true; isFocusable = true
                    setOnClickListener { revealHomeCard("water") }
                }
                waterCard.addView(ifaceText(t("Eau", "الماء"), 16f, p.soft))
                waterCard.addView(ifaceText(
                    t("$water verres", "$water كأس"), 30f, p.text, true))
                val drops = WaterDropsView(this).apply {
                    setColors(p); setCount(water)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(34))
                }
                waterCard.addView(drops)
                val weightCard = ifaceCard(p).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                       .apply { marginStart = dp(7); bottomMargin = dp(14) }
                    isClickable = true; isFocusable = true
                    setOnClickListener { revealHomeCard("weight") }
                }
                weightCard.addView(ifaceText(t("Poids", "الوزن"), 16f, p.soft))
                weightCard.addView(ifaceText(
                    t("$weightText kg", "$weightText كلغ"), 30f, p.text, true))
                weightCard.addView(ifaceText(
                    if (targetText != null) t("vers $targetText kg", "نحو $targetText كلغ")
                    else t("objectif à configurer", "حدّد هدفك"), 16f, p.soft))
                row.addView(waterCard); row.addView(weightCard)
                container.addView(row)
                container.addView(ifaceButton(
                    t("Synchroniser", "مزامنة"), p) { syncAll() })
            }
        }
        if (currentTab == "home") applyInterfaceVisibility()
    }

    // --- Dashboards modernes v2.7 : 5 modèles des maquettes du
    // 2026-12-19 (Néon Sport, Calme Spa, Verre Glass, Énergie Lime,
    // Nuit Premium Plus). Palette + mise en page, données réelles,
    // toucher une zone révèle la carte détaillée comme en v2.1. ---
    private fun renderDashboard(
        container: LinearLayout, p: Palette, layout: String,
        steps: Int, goal: Int, water: Int, weight: Double?,
        syncAll: () -> Unit
    ) {
        fun c(hex: String) = Color.parseColor(hex)
        // Une couleur par mesure, adaptée si le mode sombre automatique
        // a basculé un modèle clair en palette nuit.
        val bright = p.dark
        val colScore: Int; val colSteps: Int; val colWater: Int
        val colWeight: Int; val colSleep: Int
        when (layout) {
            "dash_premium" -> {
                // Couleur constante par mesure : score/pas turquoise,
                // eau bleu, poids or, sommeil violet, coeur rose.
                colScore = c("#2DD4BF"); colSteps = c("#2DD4BF")
                colWater = c("#38BDF8"); colWeight = c("#E3B341")
                colSleep = c("#A78BFA")
            }
            "dash_spa" -> if (bright) {
                colScore = c("#7ED957"); colSteps = c("#7ED957")
                colWater = c("#38BDF8"); colWeight = c("#F0A868")
                colSleep = c("#A78BFA")
            } else {
                colScore = c("#4E7A5A"); colSteps = c("#4E7A5A")
                colWater = c("#2F6FA3"); colWeight = c("#B85C38")
                colSleep = c("#65579E")
            }
            "dash_glass" -> if (bright) {
                colScore = c("#A78BFA"); colSteps = c("#34D399")
                colWater = c("#38BDF8"); colWeight = c("#FBBF24")
                colSleep = c("#C084FC")
            } else {
                colScore = c("#5B4BD6"); colSteps = c("#0E7C66")
                colWater = c("#1D4ED8"); colWeight = c("#B45309")
                colSleep = c("#7C3AED")
            }
            "dash_lime" -> {
                colScore = c("#A3E635"); colSteps = c("#A3E635")
                colWater = c("#38BDF8"); colWeight = c("#FBBF24")
                colSleep = c("#A78BFA")
            }
            "dash_nuitplus" -> {
                colScore = c("#E3B341"); colSteps = c("#2DD4BF")
                colWater = c("#38BDF8"); colWeight = c("#E3B341")
                colSleep = c("#A78BFA")
            }
            else -> { // dash_neon
                colScore = c("#C084FC"); colSteps = c("#A3E635")
                colWater = c("#22D3EE"); colWeight = c("#FBBF24")
                colSleep = c("#818CF8")
            }
        }
        val track = when {
            layout == "dash_premium" -> c("#24506E")
            p.dark -> c("#26314F")
            else -> c("#E4E7DE")
        }
        val stepsText = "%,d".format(steps).replace(',', ' ')
        val goalText = "%,d".format(goal).replace(',', ' ')
        val startW = Prefs.startWeightKg(this)
        val targetW = Prefs.targetWeightKg(this)
        val weightText = weight?.let { formatKg(it) } ?: "—"
        val targetText = targetW?.let { formatKg(it) }
        val weightLineFr = when {
            weight != null && targetText != null ->
                "$weightText kg → $targetText kg"
            weight != null -> "$weightText kg"
            else -> "— kg"
        }
        val weightLineAr = when {
            weight != null && targetText != null ->
                "$weightText كلغ ← $targetText كلغ"
            weight != null -> "$weightText كلغ"
            else -> "— كلغ"
        }
        val waterGoal = Data26.waterGoal(this).coerceAtLeast(1)
        val sleepMin = Data25.sleepMinutes(this, Prefs.todayKey())
        val sleepText = if (sleepMin > 0)
            Data23.fmtDuration(sleepMin.toInt())
        else t("pas encore de données", "لا بيانات بعد")
        val meals = Data23.mealsForDay(this, Prefs.todayKey()).size
        // Même formule que le score v2.5 : pas 40 + eau 25 +
        // sommeil 20 + repas notés 15 = 100.
        val score = minOf(40, steps * 40 / goal) +
            minOf(25, water * 25 / 8) +
            when {
                sleepMin <= 0 -> 0
                sleepMin in 420..540 -> 20
                sleepMin < 420 -> (sleepMin * 20 / 420).toInt()
                else -> maxOf(10, 20 - ((sleepMin - 540) / 30).toInt())
            } + minOf(15, meals * 5)
        fun scoreOf(ago: Int): Int {
            val st = Prefs.bestStepsForDay(this, Prefs.dayKey(ago))
               .coerceAtLeast(0)
            val wa = Prefs.waterForDay(this, Prefs.dayKey(ago))
            val sl = Data25.sleepMinutes(this, Prefs.dayKey(ago))
            val me = Data23.mealsForDay(this, Prefs.dayKey(ago)).size
            return minOf(40, st * 40 / goal) + minOf(25, wa * 25 / 8) +
                when {
                    sl <= 0 -> 0
                    sl in 420..540 -> 20
                    sl < 420 -> (sl * 20 / 420).toInt()
                    else -> maxOf(10, 20 - ((sl - 540) / 30).toInt())
                } + minOf(15, me * 5)
        }
        val scoreDelta = score - scoreOf(1)
        val remaining = if (weight != null && targetW != null)
            (weight - targetW).coerceAtLeast(0.0) else null
        val stepsPct = if (goal > 0) steps * 100 / goal else 0

        fun card(key: String?): LinearLayout {
            val box = ifaceCard(p)
            if (key!= null) {
                box.isClickable = true; box.isFocusable = true
                box.setOnClickListener {
                    if (key == "activity") selectTab("activity")
                    else revealHomeCard(key)
                }
            }
            return box
        }
        fun badge(text: String, color: Int): TextView =
            ifaceText(text, 14f, color, true).apply {
                background = rounded(
                    Color.argb(38, Color.red(color), Color.green(color),
                        Color.blue(color)), color, 16f)
                setPadding(dp(10), dp(4), dp(10), dp(4))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }
        fun bar(frac: Float, color: Int): LinearLayout {
            val f = frac.coerceIn(0f, 1f)
            return LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                background = rounded(track, track, 8f)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(10)
                ).apply { topMargin = dp(10) }
                if (f > 0f) addView(View(this@MainActivity).apply {
                    background = rounded(color, color, 8f)
                    layoutParams = LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.MATCH_PARENT, f)
                })
                if (f < 1f) addView(View(this@MainActivity).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.MATCH_PARENT, 1f - f)
                })
            }
        }
        fun ring(value: Int, max: Int, color: Int, sizeDp: Int,
                 center: String? = null): StepsRingView =
            StepsRingView(this).apply {
                setRingColors(color, color, p.text, track)
                setData(value, max, center)
                layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
            }
        fun scoreCard() {
            val box = card("activity")
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            row.addView(ring(score, 100, colScore, 124, "$score"))
            val right = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                ).apply { marginStart = dp(16) }
            }
            right.addView(ifaceText(
                t("Score santé /100", "نتيجة الصحة /100"), 17f, colScore, true))
            right.addView(ifaceText(
                when {
                    score >= 80 -> t("Excellent, continue!",
                        "ممتاز، واصل!")
                    score >= 55 -> t("Bonne journée, on continue.",
                        "يوم جيد، نواصل.")
                    score >= 30 -> t("La journée commence, un pas à la fois.",
                        "اليوم يبدأ، خطوة بعد خطوة.")
                    else -> t("Synchronise et bois un verre pour lancer la journée.",
                        "زامن واشرب كأسا لبدء اليوم.")
                }, 16f, p.text))
            val badges = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            badges.addView(badge(
                when {
                    scoreDelta > 0 -> t("↑ +$scoreDelta pts vs hier",
                        "↑ +$scoreDelta نقطة عن أمس")
                    scoreDelta < 0 -> t("↓ $scoreDelta pts vs hier",
                        "↓ $scoreDelta نقطة عن أمس")
                    else -> t("= stable vs hier", "= ثابت عن أمس")
                }, colScore))
            badges.addView(badge(
                t("Pas $stepsPct %", "الخطوات $stepsPct٪"), colSteps)
               .apply {
                    (layoutParams as LinearLayout.LayoutParams)
                       .marginStart = dp(8)
                })
            right.addView(badges)
            row.addView(right)
            box.addView(row)
            container.addView(box)
        }
        fun metricCard(
            label: String, value: String, detail: String,
            color: Int, key: String, frac: Float? = null
        ): LinearLayout {
            val box = card(key).apply {
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                   .apply { bottomMargin = dp(14) }
            }
            val iconKind = when (key) {
                "steps" -> "shoe"; "water" -> "drop"
                "weight" -> "scale"; "watch" -> "heart"
                else -> "moon"
            }
            val labelRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            labelRow.addView(IconBadgeView(this).apply {
                tag = "icon:$iconKind"
                setPalette(p); setCustomColor(color)
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
                   .apply { marginEnd = dp(8) }
            })
            labelRow.addView(ifaceText(label, 15f, color, true))
            box.addView(labelRow)
            box.addView(ifaceText(value, 29f, p.text, true))
            box.addView(ifaceText(detail, 14f, p.soft))
            if (key == "water" && layout == "dash_spa") {
                box.addView(WaterDropsView(this).apply {
                    setColors(p); setCount(water)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(30))
                })
            }
            if (frac!= null) box.addView(bar(frac, color))
            return box
        }
        fun rowOf(vararg cards: LinearLayout) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            cards.forEachIndexed { i, box ->
                val lp = box.layoutParams as LinearLayout.LayoutParams
                if (i > 0) lp.marginStart = dp(7)
                if (i < cards.size - 1) lp.marginEnd = dp(7)
                row.addView(box)
            }
            container.addView(row)
        }
        fun stepsCard() = metricCard(
            t("Pas", "الخطوات"), t("$stepsText pas", "$stepsText خطوة"),
            t("Objectif $goalText • $stepsPct %",
                "الهدف $goalText • $stepsPct٪"),
            colSteps, "steps", steps.toFloat() / goal)
        fun waterCard() = metricCard(
            t("Eau", "الماء"), t("$water verres", "$water كأس"),
            t("Objectif $waterGoal verres", "الهدف $waterGoal كأس"),
            colWater, "water", water.toFloat() / waterGoal)
        fun weightCard(withChart: Boolean) {
            val box = card("weight")
            box.addView(ifaceText(t("Poids", "الوزن"), 15f, colWeight, true))
            box.addView(ifaceText(
                t(weightLineFr, weightLineAr),
                30f, p.text, true))
            box.addView(ifaceText(
                when {
                    targetW == null -> t(
                        "Objectif à configurer dans Profil",
                        "حدّد هدفك في الملف الشخصي")
                    weight == null -> t(
                        "Première pesée à ajouter", "أضف أول وزن")
                    remaining != null && remaining > 0 -> t(
                        "Plus que ${formatKg(remaining)} kg à perdre",
                        "بقي ${formatKg(remaining)} كلغ للخسارة")
                    else -> t("Objectif atteint, bravo!", "تحقق الهدف، أحسنت!")
                },
                15f, p.soft))
            box.addView(bar(
                ProfileLogic.routeFraction(weight, startW, targetW),
                colWeight))
            if (withChart) {
                val chart = WeightChartView(this).apply {
                    setThemeColors(p)
                    emptyLabel = t("Aucune pesée pour le moment.",
                        "لا قياس وزن بعد.")
                    setEntries(Prefs.weightEntries(this@MainActivity), targetW, startW)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(150)
                    ).apply { topMargin = dp(8) }
                }
                box.addView(chart)
            }
            container.addView(box)
        }
        fun sleepCard() {
            val box = card("activity")
            box.addView(ifaceText(
                t("Sommeil", "النوم"), 15f, colSleep, true))
            box.addView(ifaceText(sleepText, 30f, p.text, true))
            box.addView(ifaceText(
                t("Nuit dernière • idéal 7 à 9 h",
                    "الليلة الماضية • المثالي 7 إلى 9 ساعات"),
                15f, p.soft))
            box.addView(bar(sleepMin / 480f, colSleep))
            box.addView(NightCurveView(this).apply {
                setLineColor(colSleep)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(64)
                ).apply { topMargin = dp(10) }
            })
            val axis = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            for (h in listOf("22h", "0h", "3h", "6h")) {
                axis.addView(ifaceText(h, 12f, p.soft).apply {
                    gravity = android.view.Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
            }
            box.addView(axis)
            if (sleepMin >= 420) box.addView(badge(
                t("Bonne nuit", "ليلة جيدة"), colSleep))
            container.addView(box)
        }
        fun syncButton() {
            container.addView(ifaceButton(
                t("Synchroniser", "مزامنة"), p) { syncAll() })
        }

        when (layout) {
            "dash_premium" -> {
                // v2.8 Dashboard Premium, synthèse originale du
                // 2026-12-19 : score narratif d'abord, anneaux pas/eau
                // lisibles d'un coup d'œil, une mesure par carte,
                // grille bento asymétrique, un grand chiffre par carte.
                // 1. Grande carte Score santé + phrase du jour.
                val scoreBox = card("activity")
                val scoreRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                }
                scoreRow.addView(StepsRingView(this).apply {
                    setRingColors(colScore, colWeight, p.text, track)
                    setData(score, 100, "$score")
                    layoutParams = LinearLayout.LayoutParams(dp(148), dp(148))
                })
                val scoreRight = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                    ).apply { marginStart = dp(16) }
                }
                scoreRight.addView(ifaceText(
                    t("Score santé /100", "نتيجة الصحة /100"),
                    16f, colScore, true))
                scoreRight.addView(ifaceText(
                    when {
                        score >= 80 -> t("Belle journée.",
                            "يوم جميل.")
                        score >= 55 -> t("Journée en bonne voie.",
                            "اليوم في الطريق الصحيح.")
                        score >= 30 -> t(
                            "Journée calme, un pas à la fois.",
                            "يوم هادئ، خطوة بعد خطوة.")
                        else -> t("La journée commence doucement.",
                            "اليوم يبدأ بهدوء.")
                    }, 21f, p.text, true))
                scoreRight.addView(badge(
                    when {
                        scoreDelta > 0 -> t("↑ +$scoreDelta pts vs hier",
                            "↑ +$scoreDelta نقطة عن أمس")
                        scoreDelta < 0 -> t("↓ $scoreDelta pts vs hier",
                            "↓ $scoreDelta نقطة عن أمس")
                        else -> t("= stable vs hier", "= ثابت عن أمس")
                    }, colWeight))
                scoreRow.addView(scoreRight)
                scoreBox.addView(scoreRow)
                container.addView(scoreBox)
                // 2. Pas et Eau côte à côte, en anneaux.
                val streak = Logic.streak(
                    (0..13).map {
                        Prefs.bestStepsForDay(this, Prefs.dayKey(it))
                    }, goal)
                fun premiumRingCard(
                    label: String, value: Int, max: Int, center: String,
                    detail: String, color: Int, key: String,
                    withDrops: Boolean
                ): LinearLayout {
                    val box = card(key).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                           .apply { bottomMargin = dp(14) }
                        gravity = android.view.Gravity.CENTER_HORIZONTAL
                    }
                    box.addView(ifaceText(label, 16f, color, true).apply {
                        gravity = android.view.Gravity.CENTER })
                    box.addView(ring(value, max, color, 118, center).apply {
                        (layoutParams as LinearLayout.LayoutParams).gravity =
                            android.view.Gravity.CENTER_HORIZONTAL
                    })
                    box.addView(ifaceText(detail, 14f, p.soft).apply {
                        gravity = android.view.Gravity.CENTER })
                    if (withDrops) box.addView(WaterDropsView(this).apply {
                        setColors(p); setCount(water)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, dp(30))
                    })
                    return box
                }
                rowOf(
                    premiumRingCard(
                        t("Pas", "الخطوات"), steps, goal, stepsText,
                        t("Objectif $goalText • $stepsPct %\n" +
                            "🔥 Série : $streak jour(s)",
                            "الهدف $goalText • $stepsPct٪\n" +
                            "🔥 السلسلة: $streak يوم"),
                        colSteps, "steps", false),
                    premiumRingCard(
                        t("Eau", "الماء"), water, waterGoal, "$water",
                        t("verres • objectif $waterGoal",
                            "كأس • الهدف $waterGoal"),
                        colWater, "water", true)
                )
                // 3. Poids pleine largeur : courbe vers l'objectif,
                // kilos restants, prévision si les données suffisent.
                val weightEntries = Prefs.weightEntries(this)
                val weightBox = card("weight")
                weightBox.addView(ifaceText(
                    t("Poids", "الوزن"), 16f, colWeight, true))
                if (weightEntries.isEmpty()) {
                    weightBox.addView(ifaceText("— kg", 32f, p.text, true))
                    weightBox.addView(ifaceText(
                        if (targetText != null) t(
                            "Pas encore de pesée : touche ici pour " +
                                "enregistrer la première, objectif " +
                                "$targetText kg.",
                            "لا قياس وزن بعد: المس هنا لتسجيل الأول، " +
                                "الهدف $targetText كلغ."
                        ) else t(
                            "Pas encore de pesée : touche ici pour " +
                                "enregistrer la première.",
                            "لا قياس وزن بعد: المس هنا لتسجيل الأول."
                        ),
                        15f, p.soft))
                } else {
                    weightBox.addView(ifaceText(
                        t(weightLineFr, weightLineAr),
                        32f, p.text, true))
                    weightBox.addView(ifaceText(
                        when {
                            targetW == null -> t(
                                "Objectif à configurer dans Profil",
                                "حدّد هدفك في الملف الشخصي")
                            remaining != null && remaining > 0 -> t(
                                "Plus que ${formatKg(remaining)} kg à perdre",
                                "بقي ${formatKg(remaining)} كلغ للخسارة")
                            else -> t("Objectif atteint, bravo!",
                                "تحقق الهدف، أحسنت!")
                        },
                        15f, p.soft))
                    weightBox.addView(bar(
                        ProfileLogic.routeFraction(weight, startW, targetW),
                        colWeight))
                    weightBox.addView(WeightChartView(this).apply {
                        setCustomColors(colWeight, colScore, p.soft,
                            p.cardStroke)
                        emptyLabel = t("Aucune pesée pour le moment.",
                            "لا قياس وزن بعد.")
                        setEntries(weightEntries, targetW, startW)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, dp(150)
                        ).apply { topMargin = dp(8) }
                    })
                    // Même prévision honnête que la carte Activité :
                    // 3 pesées sur 2 semaines minimum, pente réelle.
                    val cutoff = Prefs.dayKey(90)
                    val recent = weightEntries.filter { it.first >= cutoff }
                    val span = if (recent.size >= 2) Data25.daysBetween(
                        recent.first().first, recent.last().first) else 0
                    if (targetW != null && weight != null &&
                        recent.size >= 3 && span >= 14 &&
                        weightEntries.last().second > targetW) {
                        val xs = recent.map {
                            Data25.daysBetween(
                                recent.first().first, it.first).toDouble()
                        }
                        val ys = recent.map { it.second }
                        val mx = xs.average(); val my = ys.average()
                        var num = 0.0; var den = 0.0
                        for (i in xs.indices) {
                            num += (xs[i] - mx) * (ys[i] - my)
                            den += (xs[i] - mx) * (xs[i] - mx)
                        }
                        val slope = if (den > 0) num / den else 0.0
                        if (slope < -0.005) {
                            val daysLeft = ((weight - targetW) /
                                kotlin.math.abs(slope)).toInt()
                            val eta = Data25.addDays(
                                weightEntries.last().first, daysLeft)
                            weightBox.addView(ifaceText(
                                t("🎯 Prévision : $targetText kg vers le " +
                                    "${Data25.fmtDay(this, eta)} " +
                                    "(estimation)",
                                    "🎯 التوقع: $targetText كلغ حوالي " +
                                    "${Data25.fmtDay(this, eta)} (تقدير)"),
                                15f, colWeight, true).apply {
                                (layoutParams as LinearLayout.LayoutParams)
                                   .topMargin = dp(8)
                            })
                        }
                    }
                }
                container.addView(weightBox)
                // 4. Sommeil + fréquence cardiaque Kieslect.
                val hr = Prefs.watchHeartRate(this)?.first
                rowOf(
                    metricCard(
                        t("Sommeil", "النوم"),
                        if (sleepMin > 0) sleepText else "—",
                        if (sleepMin > 0) t(
                            "Nuit dernière • idéal 7 à 9 h",
                            "الليلة الماضية • المثالي 7 إلى 9 ساعات")
                        else t("Pas encore de données",
                            "لا بيانات بعد"),
                        colSleep, "activity",
                        if (sleepMin > 0) sleepMin / 480f else null),
                    metricCard(
                        t("Fréquence cardiaque", "نبض القلب"),
                        if (hr!= null) "$hr bpm" else "— bpm",
                        if (hr!= null) t("Montre Kieslect",
                            "ساعة Kieslect")
                        else t("Pas encore de données Kieslect",
                            "لا بيانات Kieslect بعد"),
                        c("#FB7185"), "watch")
                )
                // 5. Semaine : barres 7 jours + total.
                val weekBox = card("activity")
                val weekDays = (6 downTo 0).map {
                    Prefs.bestStepsForDay(this, Prefs.dayKey(it))
                       .coerceAtLeast(0)
                }
                val weekTotal = weekDays.sum()
                val weekTotalText = "%,d".format(weekTotal)
                   .replace(',', ' ')
                weekBox.addView(ifaceText(
                    t("Cette semaine", "هذا الأسبوع"),
                    16f, colSteps, true))
                weekBox.addView(ifaceText(
                    t("$weekTotalText pas", "$weekTotalText خطوة"),
                    30f, p.text, true))
                weekBox.addView(ifaceText(
                    t("Total des 7 derniers jours",
                        "مجموع آخر 7 أيام"), 14f, p.soft))
                val maxDay = maxOf(weekDays.max(), goal, 1)
                val barsRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.BOTTOM
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(110)
                    ).apply { topMargin = dp(12) }
                }
                val labelsRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT)
                }
                val dayFmt = SimpleDateFormat("EEE", I18n.locale(this))
                for (i in 0..6) {
                    val ago = 6 - i
                    val cal = Calendar.getInstance()
                       .apply { add(Calendar.DAY_OF_YEAR, -ago) }
                    val h = maxOf(dp(6), dp(100) * weekDays[i] / maxDay)
                    barsRow.addView(View(this).apply {
                        background = rounded(
                            if (ago == 0) colSteps else track,
                            if (ago == 0) colSteps else track, 6f)
                        layoutParams = LinearLayout.LayoutParams(
                            0, h, 1f).apply {
                            marginStart = dp(4); marginEnd = dp(4) }
                    })
                    labelsRow.addView(ifaceText(
                        dayFmt.format(cal.time), 12f,
                        if (ago == 0) colSteps else p.soft, ago == 0
                    ).apply {
                        gravity = android.view.Gravity.CENTER
                        layoutParams = LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    })
                }
                weekBox.addView(barsRow)
                weekBox.addView(labelsRow)
                container.addView(weekBox)
            }
            "dash_neon" -> {
                scoreCard()
                // Anneaux néon pas / eau, une couleur par mesure.
                fun ringCard(label: String, value: Int, max: Int,
                             detail: String, color: Int, key: String):
                        LinearLayout {
                    val box = card(key).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                           .apply { bottomMargin = dp(14) }
                        gravity = android.view.Gravity.CENTER_HORIZONTAL
                    }
                    box.addView(ring(value, max, color, 108))
                    box.addView(ifaceText(label, 16f, color, true).apply {
                        gravity = android.view.Gravity.CENTER })
                    box.addView(ifaceText(detail, 14f, p.soft).apply {
                        gravity = android.view.Gravity.CENTER })
                    return box
                }
                rowOf(
                    ringCard(t("Pas", "الخطوات"), steps, goal,
                        t("$stepsText / $goalText", "$stepsText / $goalText"),
                        colSteps, "steps"),
                    ringCard(t("Eau", "الماء"), water, waterGoal,
                        t("$water verres", "$water كأس"), colWater, "water")
                )
                weightCard(true)
                sleepCard()
            }
            "dash_spa" -> {
                scoreCard()
                rowOf(stepsCard(), waterCard())
                weightCard(true)
                sleepCard()
            }
            "dash_glass" -> {
                scoreCard()
                rowOf(stepsCard(), waterCard())
                val hr = Prefs.watchHeartRate(this)?.first
                val heart = metricCard(
                    t("Fréquence cardiaque", "نبض القلب"),
                    if (hr!= null) "$hr bpm" else "— bpm",
                    if (hr!= null) t("Montre Kieslect", "ساعة Kieslect")
                    else t("Synchronise ta montre", "زامن ساعتك"),
                    if (bright) c("#FB7185") else c("#BE123C"), "watch")
                val sleep = metricCard(
                    t("Sommeil", "النوم"), sleepText,
                    t("Nuit dernière", "الليلة الماضية"),
                    colSleep, "activity", sleepMin / 480f)
                rowOf(heart, sleep)
                weightCard(true)
            }
            "dash_lime" -> {
                // Énorme anneau de pas, chips, barres de la semaine.
                val hero = card("steps")
                hero.gravity = android.view.Gravity.CENTER_HORIZONTAL
                hero.addView(ring(steps, goal, colSteps, 248, stepsText)
                   .apply {
                        (layoutParams as LinearLayout.LayoutParams).gravity =
                            android.view.Gravity.CENTER_HORIZONTAL
                    })
                hero.addView(ifaceText(
                    t("pas aujourd'hui", "خطوة اليوم"), 17f, colSteps, true)
                   .apply { gravity = android.view.Gravity.CENTER })
                hero.addView(ifaceText(
                    t("Objectif $goalText • $stepsPct %",
                        "الهدف $goalText • $stepsPct٪"),
                    15f, p.soft).apply {
                        gravity = android.view.Gravity.CENTER })
                container.addView(hero)
                rowOf(
                    metricCard(t("Eau", "الماء"),
                        t("$water verres", "$water كأس"),
                        t("Objectif $waterGoal", "الهدف $waterGoal"),
                        colWater, "water"),
                    metricCard(t("Poids", "الوزن"),
                        t("$weightText kg", "$weightText كلغ"),
                        if (targetText != null) t("Objectif $targetText kg", "الهدف $targetText كلغ")
                        else t("Objectif à configurer", "حدّد هدفك"),
                        colWeight, "weight"),
                    metricCard(t("Sommeil", "النوم"), sleepText,
                        t("Nuit dernière", "الليلة الماضية"),
                        colSleep, "activity")
                )
                val week = card("activity")
                week.addView(ifaceText(
                    t("Cette semaine", "هذا الأسبوع"), 17f, colSteps, true))
                val days = (6 downTo 0).map {
                    Prefs.bestStepsForDay(this, Prefs.dayKey(it))
                       .coerceAtLeast(0)
                }
                val maxDay = maxOf(days.max(), goal, 1)
                val barsRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.BOTTOM
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(110)
                    ).apply { topMargin = dp(12) }
                }
                val labelsRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT)
                }
                val fmt = SimpleDateFormat("EEE", I18n.locale(this))
                for (i in 0..6) {
                    val ago = 6 - i
                    val cal = Calendar.getInstance()
                       .apply { add(Calendar.DAY_OF_YEAR, -ago) }
                    val h = maxOf(dp(6), dp(100) * days[i] / maxDay)
                    barsRow.addView(View(this).apply {
                        background = rounded(
                            if (ago == 0) colSteps else track,
                            if (ago == 0) colSteps else track, 6f)
                        layoutParams = LinearLayout.LayoutParams(
                            0, h, 1f).apply {
                            marginStart = dp(4); marginEnd = dp(4) }
                    })
                    labelsRow.addView(ifaceText(
                        fmt.format(cal.time), 12f,
                        if (ago == 0) colSteps else p.soft, ago == 0
                    ).apply {
                        gravity = android.view.Gravity.CENTER
                        layoutParams = LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    })
                }
                week.addView(barsRow)
                week.addView(labelsRow)
                val scoreRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                }
                scoreRow.addView(ring(score, 100, colScore, 84, "$score"))
                val scoreTexts = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                    ).apply { marginStart = dp(14) }
                }
                scoreTexts.addView(ifaceText(
                    t("Score santé /100", "نتيجة الصحة /100"),
                    16f, colScore, true))
                scoreTexts.addView(badge(
                    when {
                        scoreDelta > 0 -> t("↑ +$scoreDelta pts vs hier",
                            "↑ +$scoreDelta نقطة عن أمس")
                        scoreDelta < 0 -> t("↓ $scoreDelta pts vs hier",
                            "↓ $scoreDelta نقطة عن أمس")
                        else -> t("= stable vs hier", "= ثابت عن أمس")
                    }, colScore))
                scoreRow.addView(scoreTexts)
                week.addView(scoreRow)
                container.addView(week)
            }
            else -> { // dash_nuitplus
                scoreCard()
                rowOf(stepsCard(), waterCard())
                weightCard(true)
                sleepCard()
            }
        }
        syncButton()
    }

    private fun writeBackup(uri: Uri, drive: Boolean) {
        try {
            val stream = contentResolver.openOutputStream(uri)
               ?: throw IllegalStateException("fichier inaccessible")
            stream.use { out ->
                out.write(Prefs.exportJson(this).toByteArray(Charsets.UTF_8))
            }
            if (drive) {
                Prefs.setDriveBackupLastAt(this, System.currentTimeMillis())
                refreshDriveBackupStatus()
                Toast.makeText(
                    this,
                    t(
                        "Sauvegarde Google Drive terminée. Vérifie le fichier dans ton Drive.",
                        "اكتمل النسخ الاحتياطي على Google Drive. تحقق من الملف في Drive الخاص بك."
                    ),
                    Toast.LENGTH_LONG
                ).show()
            } else {
                Toast.makeText(
                    this,
                    t(
                        "Sauvegarde exportée. Garde ce fichier en lieu sûr.",
                        "تم تصدير النسخة الاحتياطية. احفظ هذا الملف في مكان آمن."
                    ),
                    Toast.LENGTH_LONG
                ).show()
            }
        } catch (e: Exception) {
            Toast.makeText(
                this,
                t("Export impossible : ${e.message}", "تعذر التصدير: ${e.message}"),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun readBackup(uri: Uri, drive: Boolean) {
        try {
            val text = contentResolver.openInputStream(uri)?.use {
                it.readBytes().toString(Charsets.UTF_8)
            }?: throw IllegalStateException("fichier illisible")
            pendingImportText = text
            AlertDialog.Builder(this)
               .setTitle(
                    if (drive) t(
                        "Restaurer depuis Google Drive?",
                        "الاستعادة من Google Drive؟"
                    ) else t(
                        "Restaurer la sauvegarde?",
                        "استعادة النسخة الاحتياطية؟"
                    )
                )
               .setMessage(t(
                    "Toutes les données actuelles de l'application seront " +
                        "remplacées par celles du fichier. Continuer?",
                    "سيتم استبدال كل بيانات التطبيق الحالية ببيانات الملف. المتابعة؟"
                ))
               .setPositiveButton(t("Oui, restaurer", "نعم، استعادة")) { _, _ ->
                    try {
                        val n = Prefs.importJson(this, pendingImportText?: "")
                        Toast.makeText(
                            this,
                            t(
                                "Sauvegarde restaurée ($n données).",
                                "تمت استعادة النسخة الاحتياطية ($n بيانات)."
                            ),
                            Toast.LENGTH_LONG
                        ).show()
                        Scheduler.scheduleAll(this)
                        recreate()
                    } catch (e: Exception) {
                        Toast.makeText(
                            this,
                            t(
                                "Fichier de sauvegarde invalide : ${e.message}",
                                "ملف النسخة الاحتياطية غير صالح: ${e.message}"
                            ),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
               .setNegativeButton(t("Annuler", "إلغاء"), null)
               .show()
        } catch (e: Exception) {
            Toast.makeText(
                this,
                t("Lecture impossible : ${e.message}", "تعذرت القراءة: ${e.message}"),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun refreshDriveBackupStatus() {
        if (!::txtDriveBackupStatus.isInitialized) return
        val last = Prefs.driveBackupLastAt(this)
        val reminder = Prefs.driveReminderEnabled(this)
        val stale = last <= 0L ||
            System.currentTimeMillis() - last > 7L * 24L * 60L * 60L * 1000L
        val base = if (last > 0L) {
            val formatted = SimpleDateFormat(
                "dd/MM/yyyy HH:mm", I18n.locale(this)
            ).format(Date(last))
            t(
                "Dernière sauvegarde Google Drive : $formatted.",
                "آخر نسخ احتياطي على Google Drive: $formatted."
            )
        } else {
            t(
                "Aucune sauvegarde Google Drive enregistrée pour le moment.",
                "لا يوجد نسخ احتياطي على Google Drive مسجل حتى الآن."
            )
        }
        txtDriveBackupStatus.text = if (reminder && stale) {
            base + "\n" + t(
                "⚠️ Pense à faire une sauvegarde Google Drive : la dernière date de plus de 7 jours, ou aucune n'a encore été faite.",
                "⚠️ فكّر في عمل نسخ احتياطي على Google Drive: مرّت أكثر من 7 أيام على آخر نسخة، أو لم يتم عمل أي نسخة بعد."
            )
        } else {
            base
        }
    }

    private fun driveErrorText(error: String?): String {
        val e = error?: ""
        val notConfigured = e.contains("invalid_client") || e.contains("Unknown") ||
            e.contains("not registered") || e.contains("DEVELOPER_ERROR") ||
            e.contains("403") || e.contains("401")
        return if (notConfigured) t(
            "Synchronisation impossible pour le moment : la connexion Google " +
                "de l'application n'est pas encore configurée dans Google Cloud " +
                "(voir le guide, une seule fois). En attendant, la sauvegarde " +
                "manuelle Google Drive ci-dessous fonctionne. Détail : $e",
            "المزامنة غير ممكنة حاليا: اتصال Google بالتطبيق لم يُهيأ بعد في " +
                "Google Cloud (انظر الدليل، مرة واحدة). في الانتظار، النسخ " +
                "الاحتياطي اليدوي على Google Drive أدناه يعمل. التفاصيل: $e"
        ) else t(
            "Synchronisation impossible : $e",
            "المزامنة غير ممكنة: $e"
        )
    }

    private fun driveSyncNowUi() {
        if (Prefs.driveAccount(this).isEmpty()) {
            Toast.makeText(this, t(
                "Choisis d'abord ton compte Gmail.",
                "اختر حساب Gmail الخاص بك أولا."
            ), Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(this, t("Synchronisation…", "جارٍ المزامنة…"), Toast.LENGTH_SHORT).show()
        DriveSync.backupNow(this, this) { ok, error ->
            refreshDriveAutoStatus()
            refreshDriveBackupStatus()
            Toast.makeText(
                this,
                if (ok) t(
                    "✅ Données synchronisées sur ton Google Drive.",
                    "✅ تمت مزامنة البيانات على Google Drive الخاص بك."
                ) else driveErrorText(error),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun driveRestoreAutoUi() {
        if (Prefs.driveAccount(this).isEmpty()) {
            Toast.makeText(this, t(
                "Choisis d'abord ton compte Gmail.",
                "اختر حساب Gmail الخاص بك أولا."
            ), Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(this, t("Recherche de la sauvegarde…", "جارٍ البحث عن النسخة…"),
            Toast.LENGTH_SHORT).show()
        DriveSync.restoreNow(this, this) { text, error ->
            when {
                text!= null -> {
                    pendingImportText = text
                    AlertDialog.Builder(this)
                       .setTitle(t(
                            "Restaurer depuis Google Drive?",
                            "الاستعادة من Google Drive؟"
                        ))
                       .setMessage(t(
                            "Toutes les données actuelles de l'application seront " +
                                "remplacées par celles de la synchronisation. Continuer?",
                            "سيتم استبدال كل بيانات التطبيق الحالية ببيانات المزامنة. المتابعة؟"
                        ))
                       .setPositiveButton(t("Oui, restaurer", "نعم، استعادة")) { _, _ ->
                            try {
                                val n = Prefs.importJson(this, pendingImportText?: "")
                                Toast.makeText(this, t(
                                    "Sauvegarde restaurée ($n données).",
                                    "تمت استعادة النسخة الاحتياطية ($n بيانات)."
                                ), Toast.LENGTH_LONG).show()
                                Scheduler.scheduleAll(this)
                                recreate()
                            } catch (e: Exception) {
                                Toast.makeText(this, t(
                                    "Sauvegarde invalide : ${e.message}",
                                    "نسخة غير صالحة: ${e.message}"
                                ), Toast.LENGTH_LONG).show()
                            }
                        }
                       .setNegativeButton(t("Annuler", "إلغاء"), null)
                       .show()
                }
                error!= null -> Toast.makeText(
                    this, driveErrorText(error), Toast.LENGTH_LONG
                ).show()
                else -> Toast.makeText(this, t(
                    "Aucune sauvegarde synchronisée trouvée sur ce compte. " +
                        "Touche d'abord « Synchroniser maintenant ».",
                    "لم يتم العثور على نسخة مزامنة في هذا الحساب. " +
                        "اضغط أولا على «المزامنة الآن»."
                ), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun refreshDriveAutoStatus() {
        val view = findViewById<TextView>(R.id.txtDriveAutoStatus)?: return
        val email = Prefs.driveAccount(this)
        val freq = when (Prefs.driveSyncFreq(this)) {
            "change" -> t("à chaque changement", "عند كل تغيير")
            "manual" -> t("manuelle", "يدوية")
            else -> t("chaque jour", "كل يوم")
        }
        val last = Prefs.driveSyncLastAt(this)
        val lastText = if (last > 0L) {
            val formatted = SimpleDateFormat(
                "dd/MM/yyyy HH:mm", I18n.locale(this)
            ).format(Date(last))
            t("Dernière synchronisation : $formatted.",
                "آخر مزامنة: $formatted.")
        } else t(
            "Pas encore de synchronisation automatique.",
            "لا توجد مزامنة تلقائية بعد."
        )
        view.text = if (email.isEmpty()) t(
            "Synchronisation automatique comme WhatsApp : choisis ton compte " +
                "Gmail, puis tes données seront sauvegardées toutes seules dans " +
                "le dossier privé de l'application sur ton Google Drive. " +
                "L'application ne voit jamais ton mot de passe.",
            "المزامنة التلقائية مثل WhatsApp: اختر حساب Gmail الخاص بك، ثم " +
                "ستُحفظ بياناتك تلقائيا في المجلد الخاص بالتطبيق على " +
                "Google Drive الخاص بك. التطبيق لا يرى كلمة المرور أبدا."
        ) else t(
            "Compte Gmail : $email\nFréquence : $freq. $lastText",
            "حساب Gmail: $email\nالتكرار: $freq. $lastText"
        )
        val p = AppTheme.current(this)
        val freqButtons = listOf(
            R.id.btnFreqDaily to "daily",
            R.id.btnFreqChange to "change",
            R.id.btnFreqManual to "manual"
        )
        for ((id, key) in freqButtons) {
            val b = findViewById<Button>(id)?: continue
            val active = Prefs.driveSyncFreq(this) == key
            b.alpha = if (active) 1.0f else 0.55f
            b.text = (if (active) "✓ " else "") + when (key) {
                "change" -> t("À chaque changement", "عند كل تغيير")
                "manual" -> t("Manuelle", "يدوية")
                else -> t("Chaque jour", "كل يوم")
            }
        }
        findViewById<Button>(R.id.btnDriveDisconnect)?.visibility =
            if (email.isEmpty()) View.GONE else View.VISIBLE
    }

    /** Vrai quand l'autorisation a été demandée depuis le bouton balance. */
    private var pendingScaleSync = false

    /** Vrai quand l'autorisation a été demandée depuis le bouton montre. */
    private var pendingWatchSync = false

    private lateinit var stepsToday: TextView
    private lateinit var stepsGoalText: TextView
    private lateinit var stepsProgress: ProgressBar
    private lateinit var stepsStatus: TextView
    private lateinit var stepsHistory: TextView
    private lateinit var btnActivityPermission: Button
    private lateinit var stepsSource: TextView
    private lateinit var btnHealthConnect: Button
    private var healthActive = false
    private lateinit var waterToday: TextView
    private lateinit var waterNext: TextView
    private lateinit var stopTimeText: TextView
    private lateinit var stopStatus: TextView
    private lateinit var switchWater: Switch
    private lateinit var btnWaterStart: Button
    private lateinit var btnWaterEnd: Button
    private lateinit var editWaterInterval: EditText
    private lateinit var switchStop: Switch
    private lateinit var btnStopTime: Button
    private lateinit var switchStopPre: Switch
    private lateinit var editStepGoal: EditText
    private lateinit var permissionStatus: TextView
    private lateinit var weightLast: TextView
    private lateinit var weightProgressText: TextView
    private lateinit var weightProgress: ProgressBar
    private lateinit var weightChart: WeightChartView
    private lateinit var editWeight: EditText
    private lateinit var weightHistory: TextView
    private lateinit var weightSource: TextView
    private lateinit var btnSyncScale: Button
    private lateinit var switchWeigh: Switch
    private lateinit var btnWeighDay: Button
    private lateinit var btnWeighTime: Button
    private lateinit var stepsStreak: TextView
    private lateinit var weekSummary: TextView
    private lateinit var switchProgressive: Switch
    private lateinit var editProgressiveCap: EditText
    private lateinit var btnUndoGoal: Button
    private lateinit var switchNight: Switch
    private lateinit var btnNightStart: Button
    private lateinit var btnNightEnd: Button
    private lateinit var switchWeekly: Switch
    private lateinit var stepsRing: StepsRingView
    private lateinit var waterDrops: WaterDropsView
    private lateinit var btnWeeklyTime: Button
    private lateinit var watchHeart: TextView
    private lateinit var watchSleep: TextView
    private lateinit var watchSpo2: TextView
    private lateinit var watchHistory: TextView
    private lateinit var btnSyncWatch: Button
    private lateinit var stepsCalories: TextView
    private lateinit var txtBmi: TextView
    private lateinit var editHeight: EditText
    private lateinit var editProfileSetupStart: EditText
    private lateinit var editProfileSetupTarget: EditText
    private lateinit var editProfileSetupHeight: EditText
    private lateinit var editProfileValuesStart: EditText
    private lateinit var editProfileValuesTarget: EditText
    private lateinit var editProfileValuesHeight: EditText
    private lateinit var waistLast: TextView
    private lateinit var waistVariation: TextView
    private lateinit var waistChart: WeightChartView
    private lateinit var editWaist: EditText
    private lateinit var switchWaistReminder: Switch
    private lateinit var waistHistory: TextView
    private lateinit var sleepLast: TextView
    private lateinit var sleepAverage: TextView
    private lateinit var sleepHistory: TextView
    private lateinit var btnSleepBed: Button
    private lateinit var btnSleepWake: Button
    private lateinit var txtWeeklyGoal: TextView
    private lateinit var weeklyGoalProgress: ProgressBar
    private lateinit var editWeeklyGoal: EditText
    private lateinit var txtBadges: TextView
    private lateinit var switchWalk: Switch
    private lateinit var txtDriveBackupStatus: TextView
    private lateinit var switchDriveReminder: Switch
    private lateinit var editWalkInterval: EditText
    private lateinit var btnWalkStart: Button
    private lateinit var btnWalkEnd: Button
    private var sleepBedMin = 23 * 60
    private var sleepWakeMin = 7 * 60

    private var sensorManager: SensorManager? = null
    private var stepSensor: Sensor? = null
    private val handler = Handler(Looper.getMainLooper())
    private var lastPaletteKey = ""
    private val minuteTicker = object : Runnable {
        override fun run() {
            // v2.6 : bascule jour/nuit automatique quand l'heure arrive.
            val key = AppTheme.current(this@MainActivity).key
            if (lastPaletteKey.isNotEmpty() && key!= lastPaletteKey) {
                applyTheme()
            }
            lastPaletteKey = key
            refreshStopStatus()
            // v2.9.8 : compte à rebours du jeûne en direct.
            extras298.refreshCountdown()
            waterNext.text = Scheduler.nextWaterText(this@MainActivity)
            handler.postDelayed(this, 30_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        // v3.2.0 (API 36) : edge-to-edge forcé, aucun opt-out.
        // Insets barres système + clavier appliqués à la racine pour
        // que ni l'en-tête ni la navigation basse ne soient coupés.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val root = findViewById<View>(R.id.rootLayout)
            root.setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                val ime = insets.getInsets(WindowInsets.Type.ime())
                v.setPadding(bars.left, bars.top, bars.right,
                    maxOf(bars.bottom, ime.bottom))
                insets
            }
            root.requestApplyInsets()
        }
        window.decorView.layoutDirection =
            if (I18n.isArabic(this)) View.LAYOUT_DIRECTION_RTL
            else View.LAYOUT_DIRECTION_LTR
        bindViews()
        extras23.build()
        extras25.build()
        extras26.build()
        extras295.build()
        extras296.build()
        extras297.build()
        extras298.build()
        extras299.build()
        extras310.build()
        applyLanguage()
        applyTheme()
        setupNavigation()
        sensorManager = getSystemService(SENSOR_SERVICE) as? SensorManager
        stepSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
        setupListeners()
        loadSettingsIntoUi()
        Scheduler.scheduleAll(this)
        // v2.5 : écran de verrouillage AVANT d'afficher les données.
        if (Prefs.biometricLockEnabled(this)) {
            unlockedThisSession = false
            showLockScreen()
        } else {
            unlockedThisSession = true
        }
        refreshAll()
        handleShortcut(intent)
    }

    override fun onResume() {
        super.onResume()
        extras310.onAppResume()
        // v2.5 : verrou actif et session non déverrouillée, ou retour
        // après plus d'1 minute en arrière-plan : on reverrouille.
        if (Prefs.biometricLockEnabled(this) &&!lockPromptInFlight) {
            val awayTooLong = unlockedThisSession &&
                backgroundAtMillis > 0L &&
                System.currentTimeMillis() - backgroundAtMillis > 60_000L
            if (!unlockedThisSession || awayTooLong) {
                unlockedThisSession = false
                showLockScreen()
                // v2.9.4 : empreinte automatique seulement si L'utilisateur
                // l'a réactivée dans Profil > Sécurité.
                if (Prefs.autoFingerprintEnabled(this)) promptUnlock()
                return
            }
        }
        backgroundAtMillis = 0L
        resumeTasks()
    }

    /** Tâches de reprise, seulement une fois l'app déverrouillée. */
    private fun resumeTasks() {
        refreshSecurityUi()
        // v2.6 : rattrapage de la sauvegarde locale nocturne.
        Data26.maybeLocalBackup(this)
        DriveSync.maybeAutoSync(this)
        // v2.4 : rattrapage du conseil du matin si l'alarme a été
        // retardée (conditions vérifiées dans MorningAdvice).
        MorningAdvice.maybeCatchUp(this) { result ->
            Scheduler.scheduleAll(this)
            refreshCoachUi()
            if (result == "ok") {
                Toast.makeText(
                    this,
                    t(
                        "☀️ Ton conseil du matin est dans la carte Coach IA.",
                        "☀️ نصيحة الصباح الخاصة بك في بطاقة المدرب الذكي."
                    ),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
        startStepSensor()
        refreshAll()
        handler.removeCallbacks(minuteTicker)
        handler.post(minuteTicker)
    }

    override fun onPause() {
        super.onPause()
        extras310.onAppPause()
        sensorManager?.unregisterListener(this)
        handler.removeCallbacks(minuteTicker)
    }

    override fun onStop() {
        super.onStop()
        // v2.5 : mémoriser le départ en arrière-plan (sauf invite
        // biométrique / code du téléphone en cours).
        if (unlockedThisSession &&!lockPromptInFlight &&
            backgroundAtMillis == 0L
        ) {
            backgroundAtMillis = System.currentTimeMillis()
        }
    }

    private fun bindViews() {
        stepsToday = findViewById(R.id.stepsToday)
        stepsGoalText = findViewById(R.id.stepsGoalText)
        stepsProgress = findViewById(R.id.stepsProgress)
        stepsStatus = findViewById(R.id.stepsStatus)
        stepsHistory = findViewById(R.id.stepsHistory)
        btnActivityPermission = findViewById(R.id.btnActivityPermission)
        stepsSource = findViewById(R.id.stepsSource)
        btnHealthConnect = findViewById(R.id.btnHealthConnect)
        waterToday = findViewById(R.id.waterToday)
        waterNext = findViewById(R.id.waterNext)
        stopTimeText = findViewById(R.id.stopTimeText)
        stopStatus = findViewById(R.id.stopStatus)
        switchWater = findViewById(R.id.switchWater)
        btnWaterStart = findViewById(R.id.btnWaterStart)
        btnWaterEnd = findViewById(R.id.btnWaterEnd)
        editWaterInterval = findViewById(R.id.editWaterInterval)
        switchStop = findViewById(R.id.switchStop)
        btnStopTime = findViewById(R.id.btnStopTime)
        switchStopPre = findViewById(R.id.switchStopPre)
        editStepGoal = findViewById(R.id.editStepGoal)
        permissionStatus = findViewById(R.id.permissionStatus)
        weightLast = findViewById(R.id.weightLast)
        weightProgressText = findViewById(R.id.weightProgressText)
        weightProgress = findViewById(R.id.weightProgress)
        weightChart = findViewById(R.id.weightChart)
        editWeight = findViewById(R.id.editWeight)
        weightHistory = findViewById(R.id.weightHistory)
        weightSource = findViewById(R.id.weightSource)
        btnSyncScale = findViewById(R.id.btnSyncScale)
        switchWeigh = findViewById(R.id.switchWeigh)
        btnWeighDay = findViewById(R.id.btnWeighDay)
        btnWeighTime = findViewById(R.id.btnWeighTime)
        stepsStreak = findViewById(R.id.stepsStreak)
        weekSummary = findViewById(R.id.weekSummary)
        switchProgressive = findViewById(R.id.switchProgressive)
        editProgressiveCap = findViewById(R.id.editProgressiveCap)
        btnUndoGoal = findViewById(R.id.btnUndoGoal)
        switchNight = findViewById(R.id.switchNight)
        btnNightStart = findViewById(R.id.btnNightStart)
        btnNightEnd = findViewById(R.id.btnNightEnd)
        switchWeekly = findViewById(R.id.switchWeekly)
        btnWeeklyTime = findViewById(R.id.btnWeeklyTime)
        stepsRing = findViewById(R.id.stepsRing)
        waterDrops = findViewById(R.id.waterDrops)
        watchHeart = findViewById(R.id.watchHeart)
        watchSleep = findViewById(R.id.watchSleep)
        watchSpo2 = findViewById(R.id.watchSpo2)
        watchHistory = findViewById(R.id.watchHistory)
        btnSyncWatch = findViewById(R.id.btnSyncWatch)
        stepsCalories = findViewById(R.id.stepsCalories)
        txtBmi = findViewById(R.id.txtBmi)
        editHeight = findViewById(R.id.editHeight)
        editProfileSetupStart = findViewById(R.id.editProfileSetupStart)
        editProfileSetupTarget = findViewById(R.id.editProfileSetupTarget)
        editProfileSetupHeight = findViewById(R.id.editProfileSetupHeight)
        editProfileValuesStart = findViewById(R.id.editProfileValuesStart)
        editProfileValuesTarget = findViewById(R.id.editProfileValuesTarget)
        editProfileValuesHeight = findViewById(R.id.editProfileValuesHeight)
        waistLast = findViewById(R.id.waistLast)
        waistVariation = findViewById(R.id.waistVariation)
        waistChart = findViewById(R.id.waistChart)
        editWaist = findViewById(R.id.editWaist)
        switchWaistReminder = findViewById(R.id.switchWaistReminder)
        waistHistory = findViewById(R.id.waistHistory)
        sleepLast = findViewById(R.id.sleepLast)
        sleepAverage = findViewById(R.id.sleepAverage)
        sleepHistory = findViewById(R.id.sleepHistory)
        btnSleepBed = findViewById(R.id.btnSleepBed)
        btnSleepWake = findViewById(R.id.btnSleepWake)
        txtWeeklyGoal = findViewById(R.id.txtWeeklyGoal)
        weeklyGoalProgress = findViewById(R.id.weeklyGoalProgress)
        editWeeklyGoal = findViewById(R.id.editWeeklyGoal)
        txtBadges = findViewById(R.id.txtBadges)
        switchWalk = findViewById(R.id.switchWalk)
        txtDriveBackupStatus = findViewById(R.id.txtDriveBackupStatus)
        switchDriveReminder = findViewById(R.id.switchDriveReminder)
        editWalkInterval = findViewById(R.id.editWalkInterval)
        btnWalkStart = findViewById(R.id.btnWalkStart)
        btnWalkEnd = findViewById(R.id.btnWalkEnd)
        sleepBedMin = Prefs.manualSleepBed(this)
        sleepWakeMin = Prefs.manualSleepWake(this)
    }

    private fun setupNavigation() {
        findViewById<View>(R.id.tabHome).setOnClickListener { selectTab("home") }
        findViewById<View>(R.id.tabActivity).setOnClickListener { selectTab("activity") }
        findViewById<View>(R.id.tabProfile).setOnClickListener { selectTab("profile") }
        findViewById<View>(R.id.profilePhoto).setOnClickListener {
            photoLauncher.launch("image/*")
        }
        findViewById<View>(R.id.profilePhotoBig).setOnClickListener {
            photoLauncher.launch("image/*")
        }
        findViewById<Button>(R.id.btnChoosePhoto).setOnClickListener {
            photoLauncher.launch("image/*")
        }
        findViewById<Button>(R.id.btnRemovePhoto).setOnClickListener {
            val f = ProfilePhotoView.photoFile(this)
            if (f.exists()) f.delete()
            refreshProfilePhoto()
            Toast.makeText(
                this,
                t("Photo retirée.", "تمت إزالة الصورة."),
                Toast.LENGTH_SHORT
            ).show()
        }
        findViewById<View>(R.id.iconBell).setOnClickListener {
            if (!hasNotificationPermission()) {
                requestNotificationPermission()
            } else {
                Toast.makeText(
                    this,
                    t(
                        "Notifications activées. Tes rappels sont dans Profil > Réglages.",
                        "الإشعارات مفعّلة. تنبيهاتك في الملف الشخصي > الإعدادات."
                    ),
                    Toast.LENGTH_LONG
                ).show()
                selectTab("profile")
            }
        }
        refreshProfilePhoto()
        selectTab("home")
    }

    private fun setupListeners() {
        findViewById<Button>(R.id.btnWaterPlus).setOnClickListener {
            Prefs.addWater(this, 1); refreshWater()
        }
        findViewById<Button>(R.id.btnWaterMinus).setOnClickListener {
            Prefs.addWater(this, -1); refreshWater()
        }
        btnActivityPermission.setOnClickListener { requestActivityPermission() }
        btnHealthConnect.setOnClickListener { requestHealthConnect() }
        findViewById<Button>(R.id.btnNotifPermission).setOnClickListener {
            requestNotificationPermission()
        }
        findViewById<Button>(R.id.btnExactAlarm).setOnClickListener { openExactAlarmSettings() }
        findViewById<Button>(R.id.btnSave).setOnClickListener { saveSettings() }
        findViewById<Button>(R.id.btnAddWeight).setOnClickListener { addWeight() }
        findViewById<Button>(R.id.btnSaveProfileSetup).setOnClickListener {
            saveProfileValues(
                editProfileSetupStart, editProfileSetupTarget,
                editProfileSetupHeight, R.id.txtProfileSetupStatus
            )
        }
        findViewById<Button>(R.id.btnSaveProfileValues).setOnClickListener {
            saveProfileValues(
                editProfileValuesStart, editProfileValuesTarget,
                editProfileValuesHeight, R.id.txtProfileValuesStatus
            )
        }
        btnSyncScale.setOnClickListener { requestScaleSync() }
        btnSyncWatch.setOnClickListener { requestWatchSync() }
        switchWeigh.setOnCheckedChangeListener { _, checked ->
            Prefs.setWeighEnabled(this, checked); afterSettingsChanged()
        }
        btnWeighDay.setOnClickListener { pickWeighDay() }
        btnWeighTime.setOnClickListener {
            pickTime(Prefs.weighHour(this), Prefs.weighMinute(this)) { h, m ->
                Prefs.setWeighTime(this, h, m)
                loadSettingsIntoUi(); afterSettingsChanged()
            }
        }

        findViewById<Button>(R.id.btnAddWaist).setOnClickListener { addWaist() }
        switchWaistReminder.setOnCheckedChangeListener { _, checked ->
            Prefs.setWaistReminderEnabled(this, checked); afterSettingsChanged()
        }
        findViewById<Button>(R.id.btnSaveHeight).setOnClickListener { saveHeight() }
        btnSleepBed.setOnClickListener {
            pickTime(sleepBedMin / 60, sleepBedMin % 60) { h, m ->
                sleepBedMin = h * 60 + m; loadSettingsIntoUi()
            }
        }
        btnSleepWake.setOnClickListener {
            pickTime(sleepWakeMin / 60, sleepWakeMin % 60) { h, m ->
                sleepWakeMin = h * 60 + m; loadSettingsIntoUi()
            }
        }
        findViewById<Button>(R.id.btnSaveSleep).setOnClickListener {
            val minutes = Prefs.setManualSleep(this, sleepBedMin, sleepWakeMin)
            refreshSleep()
            Toast.makeText(
                this,
                t("Sommeil enregistré : ${formatDuration(minutes)}.",
                    "تم تسجيل النوم: ${formatDuration(minutes)}."),
                Toast.LENGTH_SHORT
            ).show()
        }
        findViewById<Button>(R.id.btnSaveWeeklyGoal).setOnClickListener {
            val v = editWeeklyGoal.text.toString().toIntOrNull()
            if (v == null || v!in 7000..300000) {
                Toast.makeText(this, t("Objectif semaine : entre 7 000 et 300 000 pas.",
                    "هدف الأسبوع: بين 7,000 و300,000 خطوة."), Toast.LENGTH_LONG).show()
            } else {
                Prefs.setWeeklyStepGoal(this, v)
                refreshWeeklyGoal(); Extras17.checkBadges(this); refreshBadges()
                Toast.makeText(this, t("Objectif de la semaine enregistré.",
                    "تم حفظ هدف الأسبوع."), Toast.LENGTH_SHORT).show()
            }
        }
        switchWalk.setOnCheckedChangeListener { _, checked ->
            Prefs.setWalkEnabled(this, checked); afterSettingsChanged()
        }
        btnWalkStart.setOnClickListener {
            pickTime(Prefs.walkStartHour(this), Prefs.walkStartMinute(this)) { h, m ->
                Prefs.setWalkWindow(this, h, m, Prefs.walkEndHour(this), Prefs.walkEndMinute(this))
                loadSettingsIntoUi(); afterSettingsChanged()
            }
        }
        btnWalkEnd.setOnClickListener {
            pickTime(Prefs.walkEndHour(this), Prefs.walkEndMinute(this)) { h, m ->
                Prefs.setWalkWindow(this, Prefs.walkStartHour(this), Prefs.walkStartMinute(this), h, m)
                loadSettingsIntoUi(); afterSettingsChanged()
            }
        }
        findViewById<Button>(R.id.btnDriveExportBackup).setOnClickListener {
            try {
                driveExportLauncher.launch(
                    "sante-sauvegarde-${Prefs.todayKey()}.json"
                )
            } catch (e: Exception) {
                Toast.makeText(this, t("Export impossible : ${e.message}",
                    "تعذر التصدير: ${e.message}"), Toast.LENGTH_LONG).show()
            }
        }
        findViewById<Button>(R.id.btnDriveImportBackup).setOnClickListener {
            try {
                driveImportLauncher.launch(
                    arrayOf("application/json", "text/plain", "*/*")
                )
            } catch (e: Exception) {
                Toast.makeText(this, t("Import impossible : ${e.message}",
                    "تعذر الاستيراد: ${e.message}"), Toast.LENGTH_LONG).show()
            }
        }
        findViewById<Button>(R.id.btnChooseGmail).setOnClickListener {
            try {
                chooseAccountLauncher.launch(DriveSync.chooseAccountIntent())
            } catch (e: Exception) {
                Toast.makeText(this, t(
                    "Sélecteur de compte indisponible : ${e.message}",
                    "منتقي الحساب غير متاح: ${e.message}"
                ), Toast.LENGTH_LONG).show()
            }
        }
        findViewById<Button>(R.id.btnDriveSyncNow).setOnClickListener { driveSyncNowUi() }
        findViewById<Button>(R.id.btnDriveRestoreAuto).setOnClickListener {
            driveRestoreAutoUi()
        }
        findViewById<Button>(R.id.btnFreqDaily).setOnClickListener {
            Prefs.setDriveSyncFreq(this, "daily"); refreshDriveAutoStatus()
            Scheduler.scheduleAll(this)
        }
        findViewById<Button>(R.id.btnFreqChange).setOnClickListener {
            Prefs.setDriveSyncFreq(this, "change"); refreshDriveAutoStatus()
            Scheduler.scheduleAll(this); DriveSync.maybeAutoSync(this)
        }
        findViewById<Button>(R.id.btnFreqManual).setOnClickListener {
            Prefs.setDriveSyncFreq(this, "manual"); refreshDriveAutoStatus()
            Scheduler.scheduleAll(this)
        }
        findViewById<Button>(R.id.btnDriveDisconnect).setOnClickListener {
            Prefs.setDriveAccount(this, "")
            Prefs.setDriveSyncHash(this, "")
            refreshDriveAutoStatus()
            Toast.makeText(this, t(
                "Compte déconnecté. Tes données restent sur le téléphone " +
                    "et la sauvegarde déjà sur Drive n'est pas supprimée.",
                "تم قطع اتصال الحساب. بياناتك تبقى على الهاتف والنسخة " +
                    "الموجودة على Drive لا تُحذف."
            ), Toast.LENGTH_LONG).show()
        }
        switchDriveReminder.setOnCheckedChangeListener { _, checked ->
            Prefs.setDriveReminderEnabled(this, checked)
            refreshDriveBackupStatus()
        }
        findViewById<Button>(R.id.btnExportBackup).setOnClickListener {
            try {
                exportLauncher.launch("sante-sauvegarde-${Prefs.todayKey()}.json")
            } catch (e: Exception) {
                Toast.makeText(this, t("Export impossible : ${e.message}",
                    "تعذر التصدير: ${e.message}"), Toast.LENGTH_LONG).show()
            }
        }
        findViewById<Button>(R.id.btnImportBackup).setOnClickListener {
            try {
                importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
            } catch (e: Exception) {
                Toast.makeText(this, t("Import impossible : ${e.message}",
                    "تعذر الاستيراد: ${e.message}"), Toast.LENGTH_LONG).show()
            }
        }
        findViewById<Button>(R.id.btnShareWeek).setOnClickListener { shareWeek() }
        findViewById<Button>(R.id.btnLangFr).setOnClickListener { setLanguage("fr") }
        findViewById<Button>(R.id.btnLangAr).setOnClickListener { setLanguage("ar") }
        findViewById<Button>(R.id.btnThemeVert).setOnClickListener { setThemeChoice("vert") }
        findViewById<Button>(R.id.btnThemeNuit).setOnClickListener { setThemeChoice("nuit") }
        findViewById<Button>(R.id.btnThemeBleu).setOnClickListener { setThemeChoice("bleu") }
        findViewById<Button>(R.id.btnThemeOrange).setOnClickListener { setThemeChoice("orange") }
        findViewById<Button>(R.id.btnInterfaceGrille).setOnClickListener { setInterfaceChoice("grille") }
        findViewById<Button>(R.id.btnInterfaceAnneaux).setOnClickListener { setInterfaceChoice("anneaux") }
        findViewById<Button>(R.id.btnInterfaceJournal).setOnClickListener { setInterfaceChoice("journal") }
        findViewById<Button>(R.id.btnInterfaceMinimal).setOnClickListener { setInterfaceChoice("minimal") }
        findViewById<Button>(R.id.btnInterfaceEssentiel).setOnClickListener { setEssentielChoice() }
        findViewById<Button>(R.id.btnEssNuit).setOnClickListener { setEssentielPalette("ess_nuit") }
        findViewById<Button>(R.id.btnEssLime).setOnClickListener { setEssentielPalette("ess_lime") }
        findViewById<Button>(R.id.btnEssBleu).setOnClickListener { setEssentielPalette("ess_bleu") }
        findViewById<Button>(R.id.btnEssTerra).setOnClickListener { setEssentielPalette("ess_terra") }
        findViewById<Button>(R.id.btnDashPremium).setOnClickListener { setDashboardChoice("dash_premium") }
        findViewById<Button>(R.id.btnDashNeon).setOnClickListener { setDashboardChoice("dash_neon") }
        findViewById<Button>(R.id.btnDashSpa).setOnClickListener { setDashboardChoice("dash_spa") }
        findViewById<Button>(R.id.btnDashGlass).setOnClickListener { setDashboardChoice("dash_glass") }
        findViewById<Button>(R.id.btnDashLime).setOnClickListener { setDashboardChoice("dash_lime") }
        findViewById<Button>(R.id.btnDashNuitPlus).setOnClickListener { setDashboardChoice("dash_nuitplus") }
        switchProgressive.setOnCheckedChangeListener { _, checked ->
            Prefs.setProgressiveEnabled(this, checked); afterSettingsChanged()
        }
        btnUndoGoal.setOnClickListener {
            val prev = Prefs.previousGoal(this)
            if (prev > 0) {
                Prefs.setStepGoal(this, prev)
                Prefs.clearGoalIncrease(this)
                loadSettingsIntoUi(); afterSettingsChanged()
                Toast.makeText(
                    this,
                    t("Objectif revenu à %,d pas.", "عاد الهدف إلى %,d خطوة.")
                       .format(prev).replace(',', ' '),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        switchNight.setOnCheckedChangeListener { _, checked ->
            Prefs.setNightEnabled(this, checked); afterSettingsChanged()
        }
        btnNightStart.setOnClickListener {
            pickTime(Prefs.nightStartHour(this), Prefs.nightStartMinute(this)) { h, m ->
                Prefs.setNightWindow(
                    this, h, m, Prefs.nightEndHour(this), Prefs.nightEndMinute(this)
                )
                loadSettingsIntoUi(); afterSettingsChanged()
            }
        }
        btnNightEnd.setOnClickListener {
            pickTime(Prefs.nightEndHour(this), Prefs.nightEndMinute(this)) { h, m ->
                Prefs.setNightWindow(
                    this, Prefs.nightStartHour(this), Prefs.nightStartMinute(this), h, m
                )
                loadSettingsIntoUi(); afterSettingsChanged()
            }
        }
        switchWeekly.setOnCheckedChangeListener { _, checked ->
            Prefs.setWeeklySummaryEnabled(this, checked); afterSettingsChanged()
        }
        btnWeeklyTime.setOnClickListener {
            pickTime(
                Prefs.weeklySummaryHour(this), Prefs.weeklySummaryMinute(this)
            ) { h, m ->
                Prefs.setWeeklySummaryTime(this, h, m)
                loadSettingsIntoUi(); afterSettingsChanged()
            }
        }
        switchWater.setOnCheckedChangeListener { _, checked ->
            Prefs.setWaterEnabled(this, checked); afterSettingsChanged()
        }
        switchStop.setOnCheckedChangeListener { _, checked ->
            Prefs.setStopEnabled(this, checked); afterSettingsChanged()
        }
        switchStopPre.setOnCheckedChangeListener { _, checked ->
            Prefs.setStopPreEnabled(this, checked); afterSettingsChanged()
        }
        btnWaterStart.setOnClickListener {
            pickTime(Prefs.waterStartHour(this), Prefs.waterStartMinute(this)) { h, m ->
                Prefs.setWaterWindow(
                    this, h, m, Prefs.waterEndHour(this), Prefs.waterEndMinute(this)
                )
                loadSettingsIntoUi(); afterSettingsChanged()
            }
        }
        btnWaterEnd.setOnClickListener {
            pickTime(Prefs.waterEndHour(this), Prefs.waterEndMinute(this)) { h, m ->
                Prefs.setWaterWindow(
                    this, Prefs.waterStartHour(this), Prefs.waterStartMinute(this), h, m
                )
                loadSettingsIntoUi(); afterSettingsChanged()
            }
        }
        btnStopTime.setOnClickListener {
            pickTime(Prefs.stopHour(this), Prefs.stopMinute(this)) { h, m ->
                Prefs.setStopTime(this, h, m)
                loadSettingsIntoUi(); afterSettingsChanged()
            }
        }
        setupCoach()
    }

    // --- Coach IA : clé API personnelle (Gemini/OpenAI/Claude/NVIDIA/Meta) ---
    private var coachBusy = false
    private var morningUiUpdating = false
    private var coachMigrationNotice: String? = null

    private fun setupCoach() {
        val providers = listOf(
            R.id.btnProviderGemini to "gemini",
            R.id.btnProviderOpenAi to "openai",
            R.id.btnProviderClaude to "claude",
            R.id.btnProviderNvidia to "nvidia",
            R.id.btnProviderMeta to "meta"
        )
        val migrated = AiCoach.migrateOutdatedModels(this)
        if (migrated.isNotEmpty()) {
            coachMigrationNotice = migrated.joinToString("\n") {
                (provider, oldModel, newModel) ->
                t(
                    "ℹ️ Modèle ${AiCoach.providerLabel(provider)} mis à jour : " +
                        "« $oldModel » n'est plus disponible, remplacé par " +
                        "« $newModel ». Ta clé n'a pas été touchée.",
                    "ℹ️ تم تحديث نموذج ${AiCoach.providerLabel(provider)}: " +
                        "«$oldModel» لم يعد متاحا، واستُبدل بـ «$newModel». " +
                        "لم يُمس مفتاحك."
                )
            }
        }
        for ((id, key) in providers) {
            findViewById<Button>(id)?.setOnClickListener {
                saveCoachModelField()
                AiCoach.setProvider(this, key)
                Scheduler.scheduleAll(this)
                refreshCoachUi()
                applyTheme()
            }
        }
        findViewById<Button>(R.id.btnSaveCoachKey)?.setOnClickListener {
            saveCoachModelField()
            val field = findViewById<EditText>(R.id.editCoachKey)
            val entered = field.text.toString().trim()
            if (entered.isEmpty()) {
                Toast.makeText(
                    this,
                    t(
                        "Colle d'abord ta clé API dans le champ, puis touche " +
                            "« Enregistrer la clé ».",
                        "الصق مفتاح API أولا في الحقل، ثم المس «حفظ المفتاح»."
                    ),
                    Toast.LENGTH_LONG
                ).show()
                return@setOnClickListener
            }
            val ok = AiCoach.saveApiKey(this, AiCoach.provider(this), entered)
            field.setText("")
            Scheduler.scheduleAll(this)
            refreshCoachUi()
            Toast.makeText(
                this,
                if (ok) t(
                    "Clé ${AiCoach.providerLabel(AiCoach.provider(this))} " +
                        "enregistrée sur ton téléphone. Elle ne partira jamais " +
                        "dans tes sauvegardes.",
                    "تم حفظ مفتاح ${AiCoach.providerLabel(AiCoach.provider(this))} " +
                        "على هاتفك. لن يدخل أبدا في النسخ الاحتياطية."
                ) else t(
                    "La clé n'a pas pu être enregistrée. Réessaie.",
                    "تعذر حفظ المفتاح. حاول مرة أخرى."
                ),
                Toast.LENGTH_LONG
            ).show()
        }
        findViewById<Button>(R.id.btnRemoveCoachKey)?.setOnClickListener {
            val provider = AiCoach.provider(this)
            AlertDialog.Builder(this)
               .setTitle(t("Retirer la clé?", "إزالة المفتاح؟"))
               .setMessage(
                    t(
                        "La clé ${AiCoach.providerLabel(provider)} sera effacée " +
                            "de ton téléphone. Tu pourras la recoller plus tard.",
                        "سيُحذف مفتاح ${AiCoach.providerLabel(provider)} من هاتفك. " +
                            "يمكنك لصقه من جديد لاحقا."
                    )
                )
               .setPositiveButton(t("Retirer", "إزالة")) { _, _ ->
                    AiCoach.removeApiKey(this, provider)
                    Scheduler.scheduleAll(this)
                    refreshCoachUi()
                }
               .setNegativeButton(t("Annuler", "إلغاء"), null)
               .show()
        }
        findViewById<Button>(R.id.btnTestCoachKey)?.setOnClickListener {
            saveCoachModelField()
            if (!AiCoach.hasApiKey(this)) {
                coachNoKeyMessage()
                return@setOnClickListener
            }
            if (coachBusy) return@setOnClickListener
            coachBusy = true
            setCoachStatus(
                t(
                    "Test de la clé ${AiCoach.providerLabel(AiCoach.provider(this))}…",
                    "جارٍ اختبار مفتاح ${AiCoach.providerLabel(AiCoach.provider(this))}…"
                )
            )
            CoroutineScope(Dispatchers.Main).launch {
                val result = AiCoach.testKey(this@MainActivity, I18n.isArabic(this@MainActivity))
                coachBusy = false
                when (result) {
                    is AiCoach.Result.Ok -> setCoachStatus(
                        t(
                            "✓ Clé valide, modèle « ${AiCoach.model(this@MainActivity)} » " +
                                "répond. Tu peux poser ta première question.",
                            "✓ المفتاح صالح، والنموذج «${AiCoach.model(this@MainActivity)}» " +
                                "يرد. يمكنك طرح سؤالك الأول."
                        )
                    )
                    is AiCoach.Result.Error -> showCoachError(result)
                }
            }
        }
        findViewById<Switch>(R.id.switchCoachData)
           ?.setOnCheckedChangeListener { _, checked ->
                AiCoach.setSendHealthData(this, checked)
            }
        // v2.4 : conseil du matin, seulement si option activée ET clé
        // API enregistrée (condition de l'utilisateur).
        findViewById<Switch>(R.id.switchMorningAdvice)
           ?.setOnCheckedChangeListener { _, checked ->
                if (morningUiUpdating) return@setOnCheckedChangeListener
                Prefs.setMorningAdviceEnabled(this, checked)
                Scheduler.scheduleAll(this)
                refreshCoachUi()
                if (checked &&!AiCoach.hasApiKey(this)) {
                    Toast.makeText(
                        this,
                        t(
                            "Enregistre d'abord ta clé API : sans clé, " +
                                "aucun conseil ne sera envoyé.",
                            "سجّل مفتاح API أولا: دون مفتاح، لن تُرسل " +
                                "أي نصيحة."
                        ),
                        Toast.LENGTH_LONG
                    ).show()
                } else if (checked) {
                    MorningAdvice.maybeCatchUp(this) {
                        Scheduler.scheduleAll(this)
                        refreshCoachUi()
                    }
                }
            }
        findViewById<Button>(R.id.btnMorningAdviceTime)
           ?.setOnClickListener {
                pickTime(
                    Prefs.morningAdviceHour(this),
                    Prefs.morningAdviceMinute(this)
                ) { h, m ->
                    Prefs.setMorningAdviceTime(this, h, m)
                    Scheduler.scheduleAll(this)
                    refreshCoachUi()
                }
            }
        val quick = listOf(
            R.id.btnQuick1 to ("Analyse ma journée d'aujourd'hui et dis-moi " +
                "ce qui va bien et le point à améliorer en priorité." to
                "حلّل يومي اليوم وقل لي ما هو جيد وما هي النقطة التي يجب " +
                "تحسينها أولا."),
            R.id.btnQuick2 to ("Que puis-je manger ce soir, simple et léger, " +
                "pour rester dans mon objectif?" to
                "ماذا يمكنني أن آكل هذا المساء، بسيطا وخفيفا، للبقاء في هدفي؟"),
            R.id.btnQuick3 to ("Motive-moi en quelques phrases, avec mes " +
                "chiffres du jour." to
                "حفّزني في بضع جمل، مع أرقامي اليوم."),
            R.id.btnQuick4 to ("Prépare-moi un plan simple pour demain : pas, " +
                "eau, repas et heure d'arrêt." to
                "حضّر لي خطة بسيطة للغد: الخطوات، الماء، الوجبات ووقت التوقف.")
        )
        for ((id, question) in quick) {
            findViewById<Button>(id)?.setOnClickListener {
                sendCoachQuestion(t(question.first, question.second))
            }
        }
        findViewById<Button>(R.id.btnCoachSend)?.setOnClickListener {
            val field = findViewById<EditText>(R.id.editCoachQuestion)
            val question = field.text.toString().trim()
            if (question.isEmpty()) {
                Toast.makeText(
                    this,
                    t("Écris d'abord ta question.", "اكتب سؤالك أولا."),
                    Toast.LENGTH_SHORT
                ).show()
                return@setOnClickListener
            }
            field.setText("")
            sendCoachQuestion(question)
        }
        findViewById<Button>(R.id.btnCoachClear)?.setOnClickListener {
            AlertDialog.Builder(this)
               .setTitle(t("Effacer la conversation?", "مسح المحادثة؟"))
               .setMessage(
                    t(
                        "Tout l'historique avec le coach sera effacé de ton " +
                            "téléphone.",
                        "سيُمسح كل تاريخ المحادثة مع المدرب من هاتفك."
                    )
                )
               .setPositiveButton(t("Effacer", "مسح")) { _, _ ->
                    AiCoach.clearHistory(this)
                    refreshCoachChat()
                }
               .setNegativeButton(t("Annuler", "إلغاء"), null)
               .show()
        }
        // v2.5 : verrouillage par empreinte (Profil > Sécurité).
        findViewById<Switch>(R.id.switchBiometricLock)
           ?.setOnCheckedChangeListener { _, checked ->
                if (securityUiUpdating) return@setOnCheckedChangeListener
                if (checked) {
                    when (AppLock.status(this)) {
                        AppLock.Status.OK -> {
                            // Confirmation par empreinte avant d'activer.
                            lockPromptInFlight = true
                            AppLock.authenticate(
                                this,
                                t(
                                    "Activer le verrouillage",
                                    "تفعيل القفل"
                                ),
                                t(
                                    "Confirme avec ton empreinte ou le " +
                                        "code de ton téléphone",
                                    "أكّد ببصمتك أو رمز هاتفك"
                                ),
                                onSuccess = {
                                    lockPromptInFlight = false
                                    Prefs.setBiometricLockEnabled(this, true)
                                    unlockedThisSession = true
                                                        refreshSecurityUi()
                                    Toast.makeText(
                                        this,
                                        t(
                                            "Verrouillage par empreinte activé.",
                                            "تم تفعيل قفل البصمة."
                                        ),
                                        Toast.LENGTH_LONG
                                    ).show()
                                },
                                onError = { message ->
                                    lockPromptInFlight = false
                                    refreshSecurityUi()
                                    Toast.makeText(
                                        this, message, Toast.LENGTH_LONG
                                    ).show()
                                }
                            )
                        }
                        else -> {
                            // Pas d'empreinte / pas de code : on n'active
                            // rien, message clair dans la carte.
                            refreshSecurityUi()
                            Toast.makeText(
                                this,
                                findViewById<TextView>(
                                    R.id.txtSecurityStatus
                                )?.text?: "",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                } else {
                    // Désactivation seulement après déverrouillage réussi
                    // dans cette session, confirmé par empreinte/code.
                    if (!unlockedThisSession) {
                        refreshSecurityUi()
                        return@setOnCheckedChangeListener
                    }
                    lockPromptInFlight = true
                    AppLock.authenticate(
                        this,
                        t(
                            "Désactiver le verrouillage",
                            "تعطيل القفل"
                        ),
                        t(
                            "Confirme avec ton empreinte ou le code " +
                                "de ton téléphone",
                            "أكّد ببصمتك أو رمز هاتفك"
                        ),
                        onSuccess = {
                            lockPromptInFlight = false
                            Prefs.setBiometricLockEnabled(this, false)
                                        refreshSecurityUi()
                            Toast.makeText(
                                this,
                                t(
                                    "Verrouillage par empreinte désactivé.",
                                    "تم تعطيل قفل البصمة."
                                ),
                                Toast.LENGTH_LONG
                            ).show()
                        },
                        onError = { message ->
                            lockPromptInFlight = false
                            refreshSecurityUi()
                            Toast.makeText(
                                this, message, Toast.LENGTH_LONG
                            ).show()
                        }
                    )
                }
            }
        findViewById<Button>(R.id.btnAndroidSecurity)
           ?.setOnClickListener {
                try {
                    startActivity(
                        Intent(Settings.ACTION_SECURITY_SETTINGS)
                    )
                } catch (e: Exception) {
                    try {
                        startActivity(Intent(Settings.ACTION_SETTINGS))
                    } catch (e2: Exception) {
                        Toast.makeText(
                            this,
                            t(
                                "Ouvre les paramètres Android > Sécurité " +
                                    "> Empreinte digitale.",
                                "افتح إعدادات أندرويد > الأمان > بصمة الإصبع."
                            ),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        // v2.9.4 : empreinte automatique (désactivée par défaut).
        findViewById<Switch>(R.id.switchAutoFingerprint)
           ?.setOnCheckedChangeListener { _, checked ->
                if (securityUiUpdating) return@setOnCheckedChangeListener
                Prefs.setAutoFingerprintEnabled(this, checked)
                Toast.makeText(
                    this,
                    if (checked) t(
                        "Empreinte automatique activée à l'ouverture.",
                        "تم تفعيل البصمة التلقائية عند الفتح."
                    ) else t(
                        "Empreinte seulement quand tu touches l'icône.",
                        "البصمة فقط عندما تلمس الأيقونة."
                    ),
                    Toast.LENGTH_LONG
                ).show()
            }
        findViewById<Button>(R.id.btnSetAppCode)
           ?.setOnClickListener { confirmSecurityThen { showSetAppCodeDialog() } }
        findViewById<Button>(R.id.btnRemoveAppCode)
           ?.setOnClickListener {
                confirmSecurityThen {
                    AppLock.removeAppCode(this)
                    refreshSecurityUi()
                    Toast.makeText(
                        this,
                        t(
                            "Code de l'application retiré. L'empreinte et " +
                                "le code du téléphone restent disponibles.",
                            "تمت إزالة رمز التطبيق. تبقى البصمة ورمز الهاتف متاحين."
                        ),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        refreshSecurityUi()
        refreshCoachUi()
        refreshCoachChat()
    }

    /** v2.9.4 : confirmer par empreinte/code téléphone si le verrou
     *  est actif, avant de définir/changer/retirer le code de l'app. */
    private fun confirmSecurityThen(action: () -> Unit) {
        if (!Prefs.biometricLockEnabled(this)) {
            action()
            return
        }
        if (!unlockedThisSession) {
            Toast.makeText(
                this,
                t(
                    "Déverrouille d'abord l'application.",
                    "ألغ قفل التطبيق أولا."
                ),
                Toast.LENGTH_LONG
            ).show()
            return
        }
        lockPromptInFlight = true
        AppLock.authenticate(
            this,
            t("Confirmer", "تأكيد"),
            t(
                "Confirme avec ton empreinte ou le code de ton téléphone",
                "أكّد ببصمتك أو رمز هاتفك"
            ),
            onSuccess = {
                lockPromptInFlight = false
                action()
            },
            onError = { message ->
                lockPromptInFlight = false
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            }
        )
    }

    /** v2.9.4 : définir/changer le code personnel (4 à 8 chiffres). */
    private fun showSetAppCodeDialog() {
        val pad = dp(20)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, dp(8), pad, 0)
        }
        fun codeField(hintFr: String, hintAr: String) = EditText(this).apply {
            hint = t(hintFr, hintAr)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            gravity = android.view.Gravity.CENTER
            textSize = 20f
        }
        val first = codeField(
            "Nouveau code (4 à 8 chiffres)", "الرمز الجديد (4 إلى 8 أرقام)"
        )
        val second = codeField(
            "Retape le même code", "أعد كتابة الرمز نفسه"
        )
        box.addView(first)
        box.addView(second)
        AlertDialog.Builder(this)
           .setTitle(
                t(
                    "Code de l'application", "رمز التطبيق"
                )
            )
           .setMessage(
                t(
                    "Ce code te permettra d'entrer en le tapant, sans " +
                        "empreinte. Il reste haché sur ce téléphone, " +
                        "jamais dans les sauvegardes. Ne le partage pas.",
                    "سيسمح لك هذا الرمز بالدخول بكتابته، دون بصمة. يبقى " +
                        "مشفرا على هذا الهاتف، ولا يدخل أبدا في النسخ " +
                        "الاحتياطية. لا تشاركه."
                )
            )
           .setView(box)
           .setPositiveButton(t("Enregistrer", "حفظ")) { _, _ ->
                val code = first.text.toString().trim()
                val again = second.text.toString().trim()
                when {
                    code.length!in 4..8 ||!code.all { it.isDigit() } ->
                        Toast.makeText(
                            this,
                            t(
                                "Le code doit faire 4 à 8 chiffres.",
                                "يجب أن يكون الرمز من 4 إلى 8 أرقام."
                            ),
                            Toast.LENGTH_LONG
                        ).show()
                    code!= again -> Toast.makeText(
                        this,
                        t(
                            "Les deux codes ne sont pas identiques, réessaie.",
                            "الرمزان غير متطابقين، حاول مرة أخرى."
                        ),
                        Toast.LENGTH_LONG
                    ).show()
                    else -> {
                        AppLock.setAppCode(this, code)
                        refreshSecurityUi()
                        Toast.makeText(
                            this,
                            t(
                                "✓ Code de l'application enregistré. À " +
                                    "l'ouverture, tape-le ou touche " +
                                    "l'icône empreinte.",
                                "✓ تم حفظ رمز التطبيق. عند الفتح، اكتبه أو " +
                                    "المس أيقونة البصمة."
                            ),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
           .setNegativeButton(t("Annuler", "إلغاء"), null)
           .show()
    }

    private fun saveCoachModelField() {
        val field = findViewById<EditText>(R.id.editCoachModel)?: return
        val entered = field.text.toString().trim()
        if (entered.isNotEmpty()) {
            AiCoach.setModel(this, AiCoach.provider(this), entered)
        }
    }

    private fun setCoachStatus(text: String) {
        findViewById<TextView>(R.id.txtCoachKeyStatus)?.text = text
    }

    private fun refreshCoachUi() {
        val provider = AiCoach.provider(this)
        val label = AiCoach.providerLabel(provider)
        findViewById<EditText>(R.id.editCoachModel)?.setText(AiCoach.model(this))
        findViewById<EditText>(R.id.editCoachKey)?.setText("")
        findViewById<Switch>(R.id.switchCoachData)?.isChecked =
            AiCoach.sendHealthData(this)
        refreshMorningAdviceUi()
        val coachStatusText =
            if (AiCoach.hasApiKey(this)) t(
                "✓ Clé $label enregistrée sur ton téléphone (masquée, jamais " +
                    "dans les sauvegardes). Colle une nouvelle clé pour la remplacer.",
                "✓ مفتاح $label محفوظ على هاتفك (مخفي، ولا يدخل أبدا في النسخ " +
                    "الاحتياطية). الصق مفتاحا جديدا لاستبداله."
            ) else t(
                "Aucune clé $label pour le moment. Colle ta clé ci-dessus puis " +
                    "« Enregistrer la clé ». Ne l'envoie jamais par message, " +
                    "à personne.",
                "لا يوجد مفتاح $label حاليا. الصق مفتاحك أعلاه ثم «حفظ المفتاح». " +
                    "لا ترسله أبدا برسالة، لأي شخص."
            )
        setCoachStatus(
            listOfNotNull(coachMigrationNotice, coachStatusText)
               .joinToString("\n\n")
        )
    }

    /** v2.4 : interrupteur, heure et état du conseil du matin. */
    private fun refreshMorningAdviceUi() {
        val provider = AiCoach.provider(this)
        morningUiUpdating = true
        findViewById<Switch>(R.id.switchMorningAdvice)?.isChecked =
            Prefs.morningAdviceEnabled(this)
        morningUiUpdating = false
        val chosen = "%02d:%02d".format(
            Prefs.morningAdviceHour(this), Prefs.morningAdviceMinute(this)
        )
        findViewById<Button>(R.id.btnMorningAdviceTime)?.text = t(
            "Heure du conseil : $chosen", "وقت النصيحة: $chosen"
        )
        val status = findViewById<TextView>(R.id.txtMorningAdviceStatus)
           ?: return
        val today = Prefs.todayKey()
        val parts = mutableListOf<String>()
        if (Prefs.morningAdviceEnabled(this) &&!AiCoach.hasApiKey(this)) {
            parts += t(
                "⚠️ Enregistre d'abord ta clé API " +
                    "${AiCoach.providerLabel(provider)} ci-dessus : sans " +
                    "clé, aucun conseil ne sera envoyé.",
                "⚠️ سجّل مفتاح API الخاص بـ " +
                    "${AiCoach.providerLabel(provider)} أعلاه أولا: دون " +
                    "مفتاح، لن تُرسل أي نصيحة."
            )
        }
        val lastText = Prefs.morningAdviceLastText(this)
        val lastDate = Prefs.morningAdviceLastDate(this)
        if (!lastText.isNullOrBlank() && lastDate!= null) {
            parts += if (lastDate == today) t(
                "☀️ Conseil de ce matin :\n$lastText",
                "☀️ نصيحة هذا الصباح:\n$lastText"
            ) else t(
                "☀️ Dernier conseil ($lastDate) :\n$lastText",
                "☀️ آخر نصيحة ($lastDate):\n$lastText"
            )
        }
        val errorText = Prefs.morningAdviceErrorText(this)
        if (Prefs.morningAdviceErrorDate(this) == today &&
            lastDate!= today &&!errorText.isNullOrBlank()
        ) {
            parts += t(
                "⚠️ Conseil du matin non reçu aujourd'hui : $errorText " +
                    "Il sera redemandé à la prochaine ouverture de " +
                    "l'application ou demain matin.",
                "⚠️ لم تصل نصيحة الصباح اليوم: $errorText ستُطلب من " +
                    "جديد عند فتح التطبيق أو غدا صباحا."
            )
        }
        if (MorningAdvice.conditionsMet(this) && lastDate!= today) {
            val effective = MorningAdvice.effectiveMinute(this)
            val effectiveText = "%02d:%02d".format(
                effective / 60, effective % 60
            )
            val trigger = MorningAdvice.nextTrigger(this)
            val cal = java.util.Calendar.getInstance()
               .apply { timeInMillis = trigger }
            val todayCal = java.util.Calendar.getInstance()
            val sameDay = cal.get(java.util.Calendar.DAY_OF_YEAR) ==
                todayCal.get(java.util.Calendar.DAY_OF_YEAR) &&
                cal.get(java.util.Calendar.YEAR) ==
                todayCal.get(java.util.Calendar.YEAR)
            val whenText = if (sameDay) t("aujourd'hui", "اليوم")
                else t("demain", "غدا")
            parts += if (effectiveText!= chosen) t(
                "Prochain conseil $whenText à $effectiveText (décalé " +
                    "après ton réveil ou le s'hour).",
                "النصيحة القادمة $whenText على الساعة $effectiveText " +
                    "(مؤجلة إلى ما بعد الاستيقاظ أو السحور)."
            ) else t(
                "Prochain conseil $whenText à $effectiveText.",
                "النصيحة القادمة $whenText على الساعة $effectiveText."
            )
        }
        status.text = parts.joinToString("\n\n")
    }

    private fun refreshCoachChat() {
        val view = findViewById<TextView>(R.id.txtCoachChat)?: return
        val history = AiCoach.history(this)
        view.text = if (history.isEmpty()) t(
            "Pose ta première question au coach, ou touche une question rapide " +
                "ci-dessus.",
            "اطرح سؤالك الأول على المدرب، أو المس سؤالا سريعا أعلاه."
        ) else history.joinToString("\n\n") { (role, text) ->
            if (role == "user") t("🧑 Toi : ", "🧑 أنت: ") + text
            else t("🤖 Coach : ", "🤖 المدرب: ") + text
        }
    }

    private fun coachNoKeyMessage() {
        val label = AiCoach.providerLabel(AiCoach.provider(this))
        Toast.makeText(
            this,
            t(
                "Ajoute d'abord ta clé API $label dans la carte Coach IA, " +
                    "puis « Enregistrer la clé ».",
                "أضف أولا مفتاح API الخاص بـ $label في بطاقة المدرب الذكي، " +
                    "ثم «حفظ المفتاح»."
            ),
            Toast.LENGTH_LONG
        ).show()
    }

    /** Résumé santé du jour envoyé au coach (si l'interrupteur est activé). */
    private fun coachHealthSummary(): String {
        val steps = Prefs.stepsTodayBest(this).coerceAtLeast(0)
        val goal = Prefs.effectiveStepGoal(this)
        val water = Prefs.waterCountToday(this)
        val weights = Prefs.weightEntries(this)
        val lastWeight = weights.lastOrNull()
        val waist = Prefs.waistEntries(this).lastOrNull()
        val sleepMinutes = Prefs.watchSleepMinutesForDay(this, Prefs.todayKey())
           .takeIf { it > 0 }
           ?: Prefs.watchSleepMinutesForDay(this, Prefs.dayKey(1)).takeIf { it > 0 }
           ?: Prefs.manualSleepMinutes(this, Prefs.todayKey()).takeIf { it > 0 }
           ?: Prefs.manualSleepMinutes(this, Prefs.dayKey(1)).takeIf { it > 0 }
        val days = (0..13).map { Prefs.bestStepsForDay(this, Prefs.dayKey(it)) }
        val streak = Logic.streak(days, goal)
        val stop = "%02d:%02d".format(Prefs.stopHour(this), Prefs.stopMinute(this))
        val startW = Prefs.startWeightKg(this)
        val targetW = Prefs.targetWeightKg(this)
        return if (I18n.isArabic(this)) {
            buildString {
                append("خطوات اليوم: $steps / هدف $goal.\n")
                append("الماء اليوم: $water كوب.\n")
                if (lastWeight != null) {
                    append("آخر وزن: ${lastWeight.second} كلغ (${lastWeight.first})")
                    if (startW != null && targetW != null) append(
                        "، البداية ${ProfileLogic.formatKg(startW)} كلغ، " +
                            "الهدف ${ProfileLogic.formatKg(targetW)} كلغ، " +
                            "المتبقي ${(lastWeight.second - targetW).coerceAtLeast(0.0)} كلغ"
                    )
                    append(".\n")
                } else if (startW != null && targetW != null) append(
                    "لا توجد وزنة مسجلة بعد، الهدف من " +
                        "${ProfileLogic.formatKg(startW)} إلى " +
                        "${ProfileLogic.formatKg(targetW)} كلغ.\n"
                ) else append("لا توجد وزنة مسجلة بعد.\n")
                if (waist!= null) append("محيط الخصر: ${waist.second} سم (${waist.first}).\n")
                if (sleepMinutes!= null) {
                    append("نوم الليلة الماضية: ${sleepMinutes / 60} س ${sleepMinutes % 60} د.\n")
                }
                append("سلسلة الأيام الناجحة: $streak يوم.\n")
                append("وقت التوقف عن الأكل: $stop.")
            }
        } else {
            buildString {
                append("Pas aujourd'hui : $steps / objectif $goal.\n")
                append("Eau aujourd'hui : $water verre(s).\n")
                if (lastWeight != null) {
                    append(
                        "Dernier poids : ${lastWeight.second} kg (${lastWeight.first})"
                    )
                    if (startW != null && targetW != null) append(
                        ", départ ${ProfileLogic.formatKg(startW)} kg, " +
                            "objectif ${ProfileLogic.formatKg(targetW)} kg, " +
                            "reste ${(lastWeight.second - targetW).coerceAtLeast(0.0)} kg"
                    )
                    append(".\n")
                } else if (startW != null && targetW != null) append(
                    "Aucune pesée enregistrée, objectif de " +
                        "${ProfileLogic.formatKg(startW)} à " +
                        "${ProfileLogic.formatKg(targetW)} kg.\n"
                ) else append("Aucune pesée enregistrée.\n")
                if (waist!= null) append("Tour de taille : ${waist.second} cm (${waist.first}).\n")
                if (sleepMinutes!= null) {
                    append("Sommeil nuit dernière : ${sleepMinutes / 60} h ${sleepMinutes % 60} min.\n")
                }
                append("Série de jours réussis : $streak jour(s).\n")
                append("Heure d'arrêt de manger : $stop.")
            }
        }
    }

    private fun showCoachError(error: AiCoach.Result.Error) {
        setCoachStatus(coachErrorText(error))
    }

    private fun coachErrorText(error: AiCoach.Result.Error): String {
        val label = AiCoach.providerLabel(AiCoach.provider(this))
        val detail = if (error.detail.isNotBlank()) "\n" + error.detail else ""
        return when {
            error.kind == "no_key" -> t(
                "Aucune clé $label enregistrée. Colle ta clé puis " +
                    "« Enregistrer la clé ».",
                "لا يوجد مفتاح $label محفوظ. الصق مفتاحك ثم «حفظ " +
                    "المفتاح»."
            )
            error.kind == "network" -> t(
                "Pas de connexion internet, ou le service $label " +
                    "ne répond pas. Vérifie ta connexion et réessaie.$detail",
                "لا يوجد اتصال بالإنترنت، أو خدمة $label لا ترد. " +
                    "تحقق من اتصالك وحاول مرة أخرى.$detail"
            )
            error.httpCode == 400 || error.httpCode == 404 ||
                error.httpCode == 410 -> t(
                "$label refuse la demande : modèle « ${AiCoach.model(this)} » " +
                    "peut-être inconnu, ou clé mal copiée. Vérifie le " +
                    "modèle et la clé.$detail",
                "يرفض $label الطلب: ربما النموذج «${AiCoach.model(this)}» " +
                    "غير معروف، أو المفتاح منسوخ بشكل خاطئ. تحقق من " +
                    "النموذج والمفتاح.$detail"
            )
            error.httpCode == 401 || error.httpCode == 403 -> t(
                "Clé $label refusée : elle est invalide, expirée ou " +
                    "sans autorisation. Recopie-la depuis le site du " +
                    "fournisseur, sans espace avant ou après.$detail",
                "تم رفض مفتاح $label: غير صالح أو منتهٍ أو بدون إذن. " +
                    "انسخه من جديد من موقع المزوّد، دون مسافة قبله أو " +
                    "بعده.$detail"
            )
            error.httpCode == 429 -> t(
                "Quota $label atteint ou trop de demandes. Attends un " +
                    "peu, ou vérifie ton quota/crédit chez $label.$detail",
                "تم بلوغ حصة $label أو كثرة الطلبات. انتظر قليلا، أو " +
                    "تحقق من حصتك/رصيدك لدى $label.$detail"
            )
            else -> t(
                "Erreur $label (code ${error.httpCode}). Réessaie dans " +
                    "un moment.$detail",
                "خطأ $label (الرمز ${error.httpCode}). حاول مرة أخرى " +
                    "بعد قليل.$detail"
            )
        }
    }

    private fun sendCoachQuestion(question: String) {
        saveCoachModelField()
        if (!AiCoach.hasApiKey(this)) {
            coachNoKeyMessage()
            return
        }
        if (coachBusy) return
        coachBusy = true
        val chat = findViewById<TextView>(R.id.txtCoachChat)
        val before = chat?.text?.toString()?: ""
        chat?.text = (before + "\n\n" + t("🧑 Toi : ", "🧑 أنت: ") + question +
            "\n\n" + t("🤖 Coach : réfléchit…", "🤖 المدرب: يفكّر…")).trim()
        val summary = if (AiCoach.sendHealthData(this)) coachHealthSummary()
        else null
        CoroutineScope(Dispatchers.Main).launch {
            val result = AiCoach.ask(
                this@MainActivity, question, summary,
                I18n.isArabic(this@MainActivity)
            )
            coachBusy = false
            when (result) {
                is AiCoach.Result.Ok -> {
                    AiCoach.appendExchange(this@MainActivity, question, result.text)
                    refreshCoachChat()
                }
                is AiCoach.Result.Error -> {
                    refreshCoachChat()
                    showCoachError(result)
                    val errorText = coachErrorText(result)
                    chat?.text = ((chat?.text?.toString()?: "") + "\n\n" +
                        t("⚠️ ", "⚠️ ") + errorText).trim()
                    Toast.makeText(
                        this@MainActivity, errorText, Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun pickTime(hour: Int, minute: Int, onPicked: (Int, Int) -> Unit) {
        TimePickerDialog(this, { _, h, m -> onPicked(h, m) }, hour, minute, true).show()
    }

    private fun t(fr: String, ar: String): String = I18n.t(this, fr, ar)

    private fun setLanguage(lang: String) {
        if (Prefs.language(this)!= lang) {
            Prefs.setLanguage(this, lang)
            recreate()
        }
    }

    /** Textes statiques de l'écran, en français ou en arabe classique. */
    private fun applyLanguage() {
        fun set(id: Int, fr: String, ar: String) {
            findViewById<TextView>(id)?.text = t(fr, ar)
        }
        set(R.id.txtAppTitle, "Santé", "صحة")
        set(R.id.txtGreeting, "Bonjour", "مرحبا")
        set(R.id.txtReady, "Prêt pour aujourd'hui?", "جاهز لليوم؟")
        set(R.id.txtThemeTitle, "Thème de l'application", "مظهر التطبيق")
        set(R.id.txtInterfaceTitle, "Interface", "الواجهة")
        set(
            R.id.txtInterfaceNote,
            "Choisis la présentation de l'écran d'accueil. Elle se combine " +
                "avec ton thème de couleurs. Touche une zone pour ouvrir le détail.",
            "اختر شكل الشاشة الرئيسية. يتوافق مع مظهر الألوان. " +
                "المس أي منطقة لفتح التفاصيل."
        )
        set(
            R.id.txtEssentielNote,
            "Accueil simplifié et Activité en 5 sections. " +
                "Choisis ensuite un de ses 4 thèmes :",
            "شاشة رئيسية مبسطة ونشاط في 5 أقسام. " +
                "اختر بعدها أحد مظاهره الأربعة:"
        )
        set(
            R.id.txtDashboardNote,
            "Ou un dashboard moderne complet (palette + mise en page). " +
                "Le premier, Dashboard Premium, est recommandé :",
            "أو لوحة عصرية كاملة (ألوان + شكل الشاشة). " +
                "الأولى، لوحة بريميوم، موصى بها:"
        )
        run {
            val startW = Prefs.startWeightKg(this)
            val targetW = Prefs.targetWeightKg(this)
            if (startW != null && targetW != null) set(
                R.id.txtSubtitle,
                "Ton objectif : de ${ProfileLogic.formatKg(startW)} kg " +
                    "vers ${ProfileLogic.formatKg(targetW)} kg, un jour à la fois.",
                "هدفك: من ${ProfileLogic.formatKg(startW)} إلى " +
                    "${ProfileLogic.formatKg(targetW)} كلغ، يوما بعد يوم."
            ) else set(
                R.id.txtSubtitle,
                "Configure ton objectif ci-dessous, un jour à la fois.",
                "حدّد هدفك أسفله، يوما بعد يوم."
            )
        }
        set(R.id.txtStepsTitle, "Pas d'aujourd'hui", "خطوات اليوم")
        set(R.id.txtWaterTitle, "Eau aujourd'hui", "ماء اليوم")
        set(R.id.txtStopTitle, "Arrêter de manger", "التوقف عن الأكل")
        set(R.id.txtWeightTitle, "Mon poids", "وزني")
        set(R.id.txtProfileSetupTitle, "👋 Bienvenue dans Santé",
            "👋 مرحبا بك في صحة")
        set(
            R.id.txtProfileSetupNote,
            "Indique ton poids de départ, ton poids objectif et ta " +
                "taille. Tout reste sur ton téléphone, sans compte.",
            "أدخل وزن البداية والوزن المستهدف وطولك. كل شيء يبقى على " +
                "هاتفك، دون حساب."
        )
        set(R.id.txtProfileValuesTitle, "🎯 Mon profil et mon objectif",
            "🎯 ملفي الشخصي وهدفي")
        set(
            R.id.txtProfileValuesNote,
            "Poids de départ, poids objectif et taille : modifiables " +
                "à tout moment. Ils servent à ta route, tes paliers, " +
                "ton IMC et tes estimations.",
            "وزن البداية والوزن المستهدف والطول: قابلة للتعديل في أي " +
                "وقت. تُستخدم لطريقك ومراحلك ومؤشر كتلة جسمك وتقديراتك."
        )
        findViewById<Button>(R.id.btnSaveProfileSetup)?.text = t(
            "Enregistrer mon profil", "حفظ ملفي الشخصي")
        findViewById<Button>(R.id.btnSaveProfileValues)?.text = t(
            "Enregistrer", "حفظ")
        listOf(
            editProfileSetupStart to
                ("Ton poids de départ en kg" to "وزن البداية بالكيلوغرام"),
            editProfileValuesStart to
                ("Ton poids de départ en kg" to "وزن البداية بالكيلوغرام"),
            editProfileSetupTarget to
                ("Ton poids objectif en kg" to "الوزن المستهدف بالكيلوغرام"),
            editProfileValuesTarget to
                ("Ton poids objectif en kg" to "الوزن المستهدف بالكيلوغرام"),
            editProfileSetupHeight to
                ("Ta taille en cm" to "طولك بالسنتيمتر"),
            editProfileValuesHeight to
                ("Ta taille en cm" to "طولك بالسنتيمتر")
        ).forEach { (edit, hints) ->
            if (::editProfileSetupStart.isInitialized) {
                edit.hint = t(hints.first, hints.second)
            }
        }
        set(R.id.txtWeekTitle, "Ma semaine", "أسبوعي")
        set(R.id.txtWatchTitle, "Ma montre Kieslect", "ساعة Kieslect الخاصة بي")
        set(R.id.txtSettingsTitle, "Réglages", "الإعدادات")
        set(R.id.txtWaterSettingsTitle, "Rappels pour boire", "تنبيهات الشرب")
        set(
            R.id.txtStopSettingsTitle,
            "Heure d'arrêter de manger", "وقت التوقف عن الأكل"
        )
        set(
            R.id.txtGoalSettingsTitle,
            "Objectif de pas par jour", "هدف الخطوات اليومي"
        )
        set(
            R.id.txtWeighSettingsTitle,
            "Rappel de pesée hebdomadaire", "تنبيه الوزن الأسبوعي"
        )
        set(
            R.id.txtWeeklySettingsTitle,
            "Résumé de la semaine (dimanche)", "ملخص الأسبوع (الأحد)"
        )
        set(R.id.txtPermissionsTitle, "Autorisations", "الأذونات")
        set(
            R.id.txtIntervalLabel,
            "Rappel toutes les combien de minutes? (15 à 240)",
            "كل كم دقيقة يأتي التنبيه؟ (15 إلى 240)"
        )
        set(
            R.id.txtCapLabel,
            "Plafond de l'objectif progressif (pas par jour)",
            "سقف الهدف التدريجي (خطوة في اليوم)"
        )
        set(
            R.id.txtExactNote,
            "Sans l'autorisation « heure exacte », Android peut retarder les rappels de quelques minutes. L'application continue de fonctionner.",
            "بدون إذن «الوقت الدقيق» قد يؤخر أندرويد التنبيهات بضع دقائق. التطبيق يستمر في العمل."
        )
        set(
            R.id.txtLocalNote,
            "Données 100 % locales sur ton téléphone. Aucun compte, aucun serveur.",
            "البيانات محلية 100% على هاتفك. لا حساب ولا خادم."
        )
        findViewById<Button>(R.id.btnWaterPlus).text =
            t("J'ai bu un verre", "شربت كأسا")
        findViewById<Button>(R.id.btnWaterMinus).text = t("Annuler", "إلغاء")
        findViewById<Button>(R.id.btnAddWeight).text =
            t("Enregistrer ma pesée", "تسجيل وزني")
        btnSyncScale.text = t(
            "Synchroniser ma balance Xiaomi", "مزامنة ميزان Xiaomi الخاص بي"
        )
        btnSyncWatch.text = t(
            "Synchroniser ma montre Kieslect", "مزامنة ساعة Kieslect الخاصة بي"
        )
        findViewById<Button>(R.id.btnShareWeek).text =
            t("Partager mon résumé", "مشاركة ملخصي")
        findViewById<Button>(R.id.btnSave).text =
            t("Enregistrer les réglages", "حفظ الإعدادات")
        findViewById<Button>(R.id.btnNotifPermission).text =
            t("Autoriser les notifications", "السماح بالإشعارات")
        findViewById<Button>(R.id.btnExactAlarm).text = t(
            "Autoriser les rappels à l'heure exacte",
            "السماح بالتنبيهات في الوقت الدقيق"
        )
        btnActivityPermission.text =
            t("Autoriser le compteur de pas", "السماح بعدّاد الخطوات")
        switchWater.text = t("Activer les rappels d'eau", "تفعيل تنبيهات الماء")
        switchStop.text = t(
            "Activer ce rappel chaque jour", "تفعيل هذا التنبيه كل يوم"
        )
        switchStopPre.text = t(
            "Me prévenir aussi 15 minutes avant", "تنبيهي أيضا قبل 15 دقيقة"
        )
        switchWeigh.text = t(
            "Me rappeler de me peser chaque semaine",
            "تذكيري بالوزن كل أسبوع"
        )
        switchProgressive.text = t(
            "Objectif progressif : +500 pas après 3 jours réussis",
            "الهدف التدريجي: +500 خطوة بعد 3 أيام ناجحة"
        )
        switchNight.text = t(
            "🌙 Mode nuit : aucun rappel pendant mon sommeil",
            "🌙 وضع الليل: لا تنبيه أثناء نومي"
        )
        switchWeekly.text = t(
            "Me rappeler mon résumé chaque dimanche",
            "تذكيري بملخصي كل يوم أحد"
        )
        set(R.id.txtWaistTitle, "Mon tour de taille", "محيط خصري")
        set(R.id.txtSleepTitle, "Mon sommeil", "نومي")
        set(R.id.txtBadgesTitle, "Mes badges", "شاراتي")
        set(R.id.txtWalkTitle, "Rappel de marche", "تنبيه المشي")
        set(R.id.txtBackupTitle, "Sauvegarde de mes données", "النسخ الاحتياطي لبياناتي")
        set(
            R.id.txtWalkIntervalLabel,
            "Me rappeler toutes les combien de minutes? (15 à 240)",
            "تذكيري كل كم دقيقة؟ (15 إلى 240)"
        )
        set(
            R.id.txtBackupNote,
            "Exporte toutes tes données (réglages, poids, tour de taille, eau, " +
                "pas, série, badges) dans un fichier JSON, pour les restaurer " +
                "sur un autre téléphone.",
            "صدّر كل بياناتك (الإعدادات، الوزن، محيط الخصر، الماء، الخطوات، " +
                "السلسلة، الشارات) في ملف JSON لاستعادتها على هاتف آخر."
        )
        set(
            R.id.txtDriveBackupNote,
            "Google Drive : le fichier va dans ton Google Drive, avec ton " +
                "compte Gmail. Aucun serveur tiers ; l'application ne voit ni " +
                "ton mot de passe ni ton compte. Dans le sélecteur Android, " +
                "choisis Google Drive et ton dossier.",
            "Google Drive: يذهب الملف إلى Google Drive الخاص بك، بحساب Gmail " +
                "الخاص بك. لا يوجد خادم خارجي؛ التطبيق لا يرى كلمة المرور ولا " +
                "حسابك. في منتقي أندرويد، اختر Google Drive والمجلد الخاص بك."
        )
        findViewById<Button>(R.id.btnDriveExportBackup).text = t(
            "☁️ Sauvegarder sur Google Drive",
            "☁️ النسخ الاحتياطي على Google Drive"
        )
        findViewById<Button>(R.id.btnDriveImportBackup).text = t(
            "☁️ Restaurer depuis Google Drive",
            "☁️ الاستعادة من Google Drive"
        )
        findViewById<Button>(R.id.btnChooseGmail).text = t(
            "Choisir mon compte Gmail", "اختيار حساب Gmail الخاص بي"
        )
        findViewById<Button>(R.id.btnDriveSyncNow).text = t(
            "Synchroniser maintenant", "المزامنة الآن"
        )
        findViewById<Button>(R.id.btnDriveRestoreAuto).text = t(
            "Restaurer depuis la synchronisation", "الاستعادة من المزامنة"
        )
        findViewById<Button>(R.id.btnDriveDisconnect).text = t(
            "Déconnecter le compte", "قطع اتصال الحساب"
        )
        refreshDriveAutoStatus()
        switchDriveReminder.text = t(
            "Me rappeler ici si aucune sauvegarde Drive depuis plus de 7 jours",
            "تذكيري هنا إذا لم يتم النسخ على Drive منذ أكثر من 7 أيام"
        )
        refreshDriveBackupStatus()
        findViewById<Button>(R.id.btnAddWaist).text = t("Enregistrer", "تسجيل")
        findViewById<Button>(R.id.btnSaveHeight).text =
            t("Enregistrer ma taille", "تسجيل طولي")
        findViewById<Button>(R.id.btnSaveSleep).text =
            t("Enregistrer mon sommeil (manuel)", "تسجيل نومي (يدويا)")
        findViewById<Button>(R.id.btnSaveWeeklyGoal).text =
            t("Enregistrer", "حفظ")
        findViewById<Button>(R.id.btnExportBackup).text =
            t("Exporter ma sauvegarde", "تصدير النسخة الاحتياطية")
        findViewById<Button>(R.id.btnImportBackup).text =
            t("Restaurer une sauvegarde", "استعادة نسخة احتياطية")
        switchWaistReminder.text = t(
            "Me le rappeler le jour de la pesée", "تذكيري به يوم الوزن"
        )
        switchWalk.text = t(
            "🚶 Me rappeler de me lever et marcher 2 minutes",
            "🚶 تذكيري بالقيام والمشي دقيقتين"
        )
        editWaist.hint = t("Tour de taille en cm", "محيط الخصر بالسم")
        editHeight.hint = t("Ta taille en cm", "طولك بالسم")
        editWeeklyGoal.hint = t("Objectif pas / semaine", "هدف الخطوات / الأسبوع")
        editWalkInterval.hint = t("Toutes les combien de minutes?", "كل كم دقيقة؟")
        findViewById<TextView>(R.id.txtMorningMessage).text =
            Extras17.morningMessage(this)
        set(R.id.tabHomeLabel, "Accueil", "الرئيسية")
        set(R.id.tabActivityLabel, "Activité", "النشاط")
        set(R.id.tabProfileLabel, "Profil", "الملف الشخصي")
        set(R.id.txtPhotoTitle, "Ma photo", "صورتي")
        set(
            R.id.txtPhotoNote,
            "Touche le cercle en haut de l'écran ou le bouton pour choisir ta photo. " +
                "Elle reste sur ton téléphone, dans l'application, et elle est " +
                "incluse dans ta sauvegarde.",
            "المس الدائرة في أعلى الشاشة أو الزر لاختيار صورتك. تبقى على هاتفك، " +
                "داخل التطبيق، وهي مضمّنة في النسخة الاحتياطية."
        )
        // v2.5 : carte Sécurité (Profil)
        set(R.id.txtSecurityTitle, "Sécurité", "الأمان")
        findViewById<Switch>(R.id.switchBiometricLock)?.text = t(
            "Verrouiller avec mon empreinte digitale",
            "القفل ببصمة إصبعي"
        )
        set(
            R.id.txtSecurityNote,
            "À chaque ouverture, tu choisis : taper ton code de " +
                "l'application, ou toucher l'icône empreinte (ou ton " +
                "visage si ton téléphone le propose), avec le code du " +
                "téléphone en secours. L'empreinte ne se lance plus " +
                "toute seule, sauf si tu actives l'option ci-dessous. " +
                "Après plus d'1 " +
                "minute en arrière-plan, elle se reverrouille. Ton " +
                "empreinte doit d'abord être enregistrée dans les " +
                "paramètres Android > Sécurité.",
            "عند كل فتح، سيطلب التطبيق بصمتك (أو وجهك إذا اقترحه " +
                "هاتفك)، مع رمز هاتفك كبديل. بعد أكثر من دقيقة في " +
                "الخلفية، يُقفل من جديد. يجب تسجيل بصمتك أولا في " +
                "إعدادات أندرويد > الأمان."
        )
        findViewById<Switch>(R.id.switchAutoFingerprint)?.text = t(
            "Lancer l'empreinte automatiquement à l'ouverture",
            "تشغيل البصمة تلقائيا عند الفتح"
        )
        findViewById<Button>(R.id.btnRemoveAppCode)?.text = t(
            "Retirer mon code de l'application",
            "إزالة رمز التطبيق الخاص بي"
        )
        findViewById<Button>(R.id.btnAndroidSecurity)?.text = t(
            "Ouvrir les paramètres de sécurité Android",
            "فتح إعدادات أمان أندرويد"
        )
        findViewById<Button>(R.id.btnChoosePhoto).text =
            t("Choisir ma photo", "اختيار صورتي")
        findViewById<Button>(R.id.btnRemovePhoto).text =
            t("Retirer ma photo", "إزالة صورتي")
        val dateText = SimpleDateFormat("EEE d MMM", I18n.locale(this))
           .format(Date())
        findViewById<TextView>(R.id.txtDate).text =
            dateText.replaceFirstChar { it.uppercase() }
        editWeight.hint = t(
            "Poids du jour en kg", "وزن اليوم بالكلغ"
        )
        // Coach IA v2.2
        set(R.id.txtCoachTitle, "Coach IA", "المدرب الذكي")
        set(
            R.id.txtCoachNote,
            "Pose tes questions à un coach IA avec TA propre clé API : " +
                "Google Gemini, OpenAI, Anthropic Claude, NVIDIA ou Meta. Ta clé " +
                "reste sur ton téléphone, masquée, et n'entre jamais dans " +
                "tes sauvegardes. Ne l'envoie jamais par message, à personne.",
            "اطرح أسئلتك على مدرب ذكي بمفتاح API الخاص بك: Google Gemini أو " +
                "OpenAI أو Anthropic Claude أو NVIDIA أو Meta. يبقى مفتاحك على هاتفك، " +
                "مخفيا، ولا يدخل أبدا في النسخ الاحتياطية. لا ترسله أبدا " +
                "برسالة، لأي شخص."
        )
        set(R.id.txtCoachModelLabel, "Modèle", "النموذج")
        set(R.id.txtCoachKeyLabel, "Ma clé API", "مفتاح API الخاص بي")
        findViewById<EditText>(R.id.editCoachKey)?.hint =
            t("Colle ta clé API ici", "الصق مفتاح API هنا")
        findViewById<EditText>(R.id.editCoachModel)?.hint =
            t("Modèle", "النموذج")
        findViewById<Button>(R.id.btnSaveCoachKey)?.text =
            t("Enregistrer la clé", "حفظ المفتاح")
        findViewById<Button>(R.id.btnTestCoachKey)?.text =
            t("Tester la clé", "اختبار المفتاح")
        findViewById<Button>(R.id.btnRemoveCoachKey)?.text =
            t("Retirer la clé", "إزالة المفتاح")
        findViewById<Switch>(R.id.switchCoachData)?.text = t(
            "Envoyer mes données santé au coach",
            "إرسال بياناتي الصحية إلى المدرب"
        )
        set(
            R.id.txtCoachDataNote,
            "Quand c'est activé, ta question part chez le fournisseur choisi " +
                "avec un petit résumé du jour (pas, eau, poids, tour de " +
                "taille, sommeil, série), pour des réponses personnalisées. " +
                "Rien d'autre, aucun serveur intermédiaire. Désactive-le si " +
                "tu préfères garder tes données sur ton téléphone.",
            "عند التفعيل، يذهب سؤالك إلى المزوّد المختار مع ملخص صغير لليوم " +
                "(الخطوات، الماء، الوزن، محيط الخصر، النوم، السلسلة)، " +
                "لإجابات شخصية. لا شيء آخر، ولا خادم وسيط. عطّله إذا فضّلت " +
                "إبقاء بياناتك على هاتفك."
        )
        findViewById<Switch>(R.id.switchMorningAdvice)?.text = t(
            "Conseil du Coach IA chaque matin",
            "نصيحة المدرب الذكي كل صباح"
        )
        set(
            R.id.txtMorningAdviceNote,
            "Désactivé par défaut. Il ne fonctionne que si cette option " +
                "est activée ET ta clé API est enregistrée ci-dessus. " +
                "Chaque matin à l'heure choisie, un résumé de la veille " +
                "(pas, eau, sommeil, poids, série) et ton objectif du " +
                "jour partent chez le fournisseur choisi avec ta clé, " +
                "pour un conseil court affiché en notification et ici. " +
                "Un seul conseil par jour. Si l'heure tombe pendant ton " +
                "sommeil (mode nuit) ou avant le s'hour en Ramadan, il " +
                "est décalé après ton réveil ou le s'hour.",
            "معطّل افتراضيا. لا يعمل إلا إذا فعّلت هذا الخيار وسجّلت " +
                "مفتاح API أعلاه. كل صباح في الوقت المختار، يذهب ملخص " +
                "الأمس (الخطوات، الماء، النوم، الوزن، السلسلة) وهدف " +
                "اليوم إلى المزوّد المختار بمفتاحك، لنصيحة قصيرة تظهر " +
                "في إشعار وهنا. نصيحة واحدة في اليوم. إذا وقع الوقت " +
                "أثناء نومك (الوضع الليلي) أو قبل السحور في رمضان، " +
                "يُؤجَّل إلى ما بعد الاستيقاظ أو السحور."
        )
        findViewById<Button>(R.id.btnQuick1)?.text =
            t("Analyse ma journée", "حلّل يومي")
        findViewById<Button>(R.id.btnQuick2)?.text =
            t("Que manger ce soir?", "ماذا آكل هذا المساء؟")
        findViewById<Button>(R.id.btnQuick3)?.text =
            t("Motive-moi", "حفّزني")
        findViewById<Button>(R.id.btnQuick4)?.text =
            t("Plan de demain", "خطة الغد")
        findViewById<EditText>(R.id.editCoachQuestion)?.hint =
            t("Pose ta question au coach…", "اطرح سؤالك على المدرب…")
        findViewById<Button>(R.id.btnCoachSend)?.text =
            t("Envoyer", "إرسال")
        findViewById<Button>(R.id.btnCoachClear)?.text =
            t("Effacer la conversation", "مسح المحادثة")
    }


    private fun setThemeChoice(key: String) {
        // Choisir un thème classique quitte le modèle dashboard
        // ou l'interface Essentiel, pour garder un ensemble cohérent.
        if (AppTheme.isDashboard(Prefs.interfaceLayout(this)) ||
            Prefs.interfaceLayout(this) == "essentiel"
        ) {
            extras299.onExit()
            Prefs.setInterfaceLayout(this, "grille")
        }
        if (Prefs.theme(this)!= key) {
            Prefs.setTheme(this, key)
            applyTheme()
            refreshAll()
        } else {
            applyTheme()
            refreshAll()
        }
    }

    private fun gradient(c1: Int, c2: Int, radiusDp: Float): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TL_BR, intArrayOf(c1, c2)
        ).apply { cornerRadius = radiusDp * resources.displayMetrics.density }

    private fun rounded(fill: Int, stroke: Int, radiusDp: Float): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fill)
            setStroke((1 * resources.displayMetrics.density).toInt(), stroke)
            cornerRadius = radiusDp * resources.displayMetrics.density
        }

    /** Applique le thème choisi à tout l'écran, immédiatement, sans perte de données. */
    private fun applyTheme() {
        val p = AppTheme.current(this)
        window.statusBarColor = p.headerBottom
        window.navigationBarColor = p.bgBottom
        findViewById<View>(R.id.rootLayout).background =
            gradient(p.bgTop, p.bgBottom, 0f)
        findViewById<View>(R.id.bottomNav).background =
            rounded(p.card, p.cardStroke, 0f)
        findViewById<View>(R.id.headerBox).background =
            gradient(p.headerTop, p.headerBottom, 28f)
        findViewById<IconBadgeView>(R.id.iconLogo).apply {
            setPalette(p); setHeaderMode(true)
        }
        findViewById<IconBadgeView>(R.id.iconBell).apply {
            setPalette(p); setHeaderMode(true)
        }
        findViewById<ProfilePhotoView>(R.id.profilePhoto).setPalette(p)
        findViewById<ProfilePhotoView>(R.id.profilePhotoBig).setPalette(p)
        listOf(R.id.txtAppTitle, R.id.txtGreeting, R.id.txtReady, R.id.txtSubtitle, R.id.txtMorningMessage, R.id.txtDate)
           .forEach { findViewById<TextView>(it).setTextColor(p.headerText) }
        // v2.7 : en mode dashboard, en-tête comme la maquette — photo
        // ronde, « Bonjour », sous-titre, cloche en badge rond,
        // sans le grand bloc dégradé ni le titre de l'app.
        val dashMode = AppTheme.isDashboard(Prefs.interfaceLayout(this))
        val greeting = findViewById<TextView>(R.id.txtGreeting)
        val ready = findViewById<TextView>(R.id.txtReady)
        if (dashMode) {
            findViewById<View>(R.id.headerBox).background =
                rounded(Color.TRANSPARENT, Color.TRANSPARENT, 28f)
            findViewById<View>(R.id.iconLogo).visibility = View.GONE
            findViewById<View>(R.id.txtAppTitle).visibility = View.GONE
            findViewById<View>(R.id.txtSubtitle).visibility = View.GONE
            greeting.textSize = 23f
            greeting.setTypeface(greeting.typeface,
                android.graphics.Typeface.BOLD)
            greeting.setTextColor(p.text)
            ready.textSize = 16f
            ready.setTypeface(ready.typeface,
                android.graphics.Typeface.NORMAL)
            ready.setTextColor(p.soft)
            findViewById<TextView>(R.id.txtDate).setTextColor(p.soft)
            findViewById<TextView>(R.id.txtMorningMessage)
               .setTextColor(p.soft)
        } else {
            findViewById<View>(R.id.iconLogo).visibility = View.VISIBLE
            findViewById<View>(R.id.txtAppTitle).visibility = View.VISIBLE
            findViewById<View>(R.id.txtSubtitle).visibility = View.VISIBLE
            greeting.textSize = 17f
            greeting.setTypeface(greeting.typeface,
                android.graphics.Typeface.NORMAL)
            ready.textSize = 26f
            ready.setTypeface(ready.typeface,
                android.graphics.Typeface.BOLD)
        }
        if (::stepsRing.isInitialized) stepsRing.setColors(p)
        if (::waterDrops.isInitialized) waterDrops.setColors(p)
        if (::weightChart.isInitialized) weightChart.setThemeColors(p)
        if (::waistChart.isInitialized) waistChart.setThemeColors(p)

        val accentIds = setOf(R.id.stepsToday, R.id.weightLast, R.id.waistLast)
        val headerIds = setOf(
            R.id.txtAppTitle, R.id.txtGreeting, R.id.txtReady, R.id.txtSubtitle,
            R.id.txtMorningMessage, R.id.txtDate,
            R.id.tabHomeLabel, R.id.tabActivityLabel, R.id.tabProfileLabel
        )
        fun walk(v: View) {
            when {
                (v.tag as? String)?.startsWith("card") == true -> {
                    v.background = rounded(p.card, p.cardStroke, 28f)
                    v.elevation = 4f * resources.displayMetrics.density
                }
                v is IconBadgeView -> {
                    if (v.id!= R.id.iconLogo && v.id!= R.id.iconBell &&
                        v.id!= R.id.tabHomeIcon && v.id!= R.id.tabActivityIcon &&
                        v.id!= R.id.tabProfileIcon
                    ) {
                        v.setPalette(p)
                    }
                }
                v is ProfilePhotoView -> v.setPalette(p)
                v is Switch -> {
                    v.setTextColor(p.text)
                    v.thumbTintList = ColorStateList.valueOf(p.accent)
                    v.trackTintList = ColorStateList.valueOf(
                        if (p.dark) Color.parseColor("#1E3D5C") else p.cardStroke
                    )
                }
                v is Button -> {
                    v.background = gradient(p.accent, p.accent2, 24f)
                    v.setTextColor(p.onAccent)
                    v.isAllCaps = false
                    v.elevation = 2f * resources.displayMetrics.density
                    val pad = (14 * resources.displayMetrics.density).toInt()
                    v.setPadding(pad, v.paddingTop, pad, v.paddingBottom)
                }
                v is EditText -> {
                    v.background = rounded(p.field, p.cardStroke, 16f)
                    v.setTextColor(p.text)
                    v.setHintTextColor(p.soft)
                    val pad = (14 * resources.displayMetrics.density).toInt()
                    v.setPadding(pad, pad / 2, pad, pad / 2)
                }
                v is ProgressBar -> {
                    v.progressTintList = ColorStateList.valueOf(p.accent)
                    v.progressBackgroundTintList = ColorStateList.valueOf(
                        if (p.dark) Color.parseColor("#1E3D5C")
                        else Color.parseColor("#E6ECE9")
                    )
                }
                v is TextView && v.id!in headerIds -> {
                    v.setTextColor(
                        when {
                            v.id in accentIds -> p.accent
                            v.id == R.id.waterToday ->
                                if (p.dark) Color.parseColor("#38BDF8")
                                else Color.parseColor("#1976D2")
                            v.id == R.id.stopTimeText || v.id == R.id.stepsStreak ->
                                if (p.dark) p.accent2 else Color.parseColor("#D97706")
                            v.textSize >= 19f * resources.displayMetrics.scaledDensity ->
                                p.text
                            else -> p.soft
                        }
                    )
                }
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
        }
        walk(findViewById(R.id.rootLayout))
        selectTab(currentTab)

        // Pastilles du sélecteur : chaque bouton aux couleurs de son thème,
        // coche sur le thème actif.
        val choices = listOf(
            Triple(R.id.btnThemeVert, AppTheme.VERT, t("Vert Énergie", "أخضر الطاقة")),
            Triple(R.id.btnThemeNuit, AppTheme.NUIT, t("Nuit Premium", "ليل فاخر")),
            Triple(R.id.btnThemeBleu, AppTheme.BLEU, t("Bleu Calme", "أزرق هادئ")),
            Triple(R.id.btnThemeOrange, AppTheme.ORANGE, t("Orange Soleil", "برتقالي الشمس"))
        )
        for ((id, palette, name) in choices) {
            val b = findViewById<Button>(id)
            b.background = gradient(palette.accent, palette.accent2, 24f)
            b.setTextColor(palette.onAccent)
            b.text = if (palette.key == Prefs.theme(this)) "✓ $name"
            else "● $name"
        }
        val ifaceChoices = listOf(
            R.id.btnInterfaceGrille to ("grille" to
                t("▦ Grille Moderne", "▦ شبكة حديثة")),
            R.id.btnInterfaceAnneaux to ("anneaux" to
                t("◎ Anneaux", "◎ الحلقات")),
            R.id.btnInterfaceJournal to ("journal" to
                t("☰ Journal du Jour", "☰ يوميات اليوم")),
            R.id.btnInterfaceMinimal to ("minimal" to
                t("— Minimaliste", "— بسيطة")),
            R.id.btnInterfaceEssentiel to ("essentiel" to
                t("Essentiel — accueil simplifié",
                    "الأساسي — شاشة مبسطة"))
        )
        for ((id, choice) in ifaceChoices) {
            val b = findViewById<Button>(id)?: continue
            val active = choice.first == Prefs.interfaceLayout(this)
            b.background = if (active) gradient(p.accent, p.accent2, 24f)
                else rounded(p.field, p.cardStroke, 24f)
            b.setTextColor(if (active) p.onAccent else p.text)
            b.text = if (active) "✓ " + choice.second else choice.second
        }
        // Dashboards v2.7 : chaque bouton aux couleurs de son modèle,
        // coche ✓ sur le modèle actif.
        val dashChoices = listOf(
            Triple(R.id.btnDashPremium, AppTheme.DASH_PREMIUM,
                t("⭐ Dashboard Premium — recommandé",
                    "⭐ لوحة بريميوم — موصى بها")),
            Triple(R.id.btnDashNeon, AppTheme.DASH_NEON,
                t("Néon Sport", "نيون رياضي")),
            Triple(R.id.btnDashSpa, AppTheme.DASH_SPA,
                t("Calme Spa", "هدوء سبا")),
            Triple(R.id.btnDashGlass, AppTheme.DASH_GLASS,
                t("Verre Glass", "زجاجي")),
            Triple(R.id.btnDashLime, AppTheme.DASH_LIME,
                t("Énergie Lime", "طاقة ليمونية")),
            Triple(R.id.btnDashNuitPlus, AppTheme.DASH_NUITPLUS,
                t("Nuit Premium Plus", "ليل فاخر بلس"))
        )
        for ((id, palette, name) in dashChoices) {
            val b = findViewById<Button>(id)?: continue
            val active = palette.key == Prefs.interfaceLayout(this)
            b.background = gradient(palette.accent, palette.accent2, 24f)
            b.setTextColor(palette.onAccent)
            b.text = if (active) "✓ $name" else "● $name"
        }
        // v2.9.9 : palettes Essentiel, chacune à ses couleurs,
        // coche sur la palette active quand Essentiel est choisi.
        val essChoices = listOf(
            Triple(R.id.btnEssNuit, AppTheme.ESS_NUIT,
                t("Nuit Premium Or", "ليل فاخر ذهبي")),
            Triple(R.id.btnEssLime, AppTheme.ESS_LIME,
                t("Énergie Lime", "طاقة ليمونية")),
            Triple(R.id.btnEssBleu, AppTheme.ESS_BLEU,
                t("Bleu Calme", "أزرق هادئ")),
            Triple(R.id.btnEssTerra, AppTheme.ESS_TERRA,
                t("Terracotta Marrakech", "طين مراكش"))
        )
        for ((id, palette, name) in essChoices) {
            val b = findViewById<Button>(id)?: continue
            val active = Prefs.interfaceLayout(this) == "essentiel" &&
                palette.key == Prefs.theme(this)
            b.background = gradient(palette.accent, palette.accent2, 24f)
            b.setTextColor(palette.onAccent)
            b.text = if (active) "✓ $name" else "● $name"
        }
        // Coach IA v2.2 : fournisseur actif en dégradé, coche ✓.
        val providerChoices = listOf(
            R.id.btnProviderGemini to ("gemini" to "Gemini"),
            R.id.btnProviderOpenAi to ("openai" to "OpenAI"),
            R.id.btnProviderClaude to ("claude" to "Claude"),
            R.id.btnProviderNvidia to ("nvidia" to "NVIDIA"),
            R.id.btnProviderMeta to ("meta" to "Meta")
        )
        for ((id, choice) in providerChoices) {
            val b = findViewById<Button>(id)?: continue
            val active = choice.first == AiCoach.provider(this)
            b.background = if (active) gradient(p.accent, p.accent2, 24f)
                else rounded(p.field, p.cardStroke, 24f)
            b.setTextColor(if (active) p.onAccent else p.text)
            b.text = if (active) "✓ " + choice.second else choice.second
        }
        // v2.9.9 : les vues dynamiques Essentiel sont reconstruites
        // après le passage générique, pour garder leurs couleurs
        // exactes (héros, route, sections).
        if (Prefs.interfaceLayout(this) == "essentiel") {
            renderInterfaceHome()
            extras299.applyActivity()
        }
    }

    private fun shareWeek() {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, WeekSummary.build(this@MainActivity))
        }
        startActivity(
            Intent.createChooser(
                intent, t("Partager mon résumé", "مشاركة ملخصي")
            )
        )
    }

    private fun refreshWeekAndStreak() {
        if (::weekSummary.isInitialized) weekSummary.text = WeekSummary.build(this)
        if (::stepsStreak.isInitialized) {
            val goal = Prefs.effectiveStepGoal(this)
            val days = (0..13).map { Prefs.bestStepsForDay(this, Prefs.dayKey(it)) }
            val streak = Logic.streak(days, goal)
            stepsStreak.text = if (streak > 0) t(
                "🔥 Série : $streak jour(s) d'affilée avec l'objectif atteint",
                "🔥 السلسلة: $streak يوم متتالٍ مع تحقيق الهدف"
            ) else t(
                "🔥 Série : 0 jour — atteins ton objectif pour la lancer!",
                "🔥 السلسلة: 0 يوم — حقق هدفك لبدئها!"
            )
        }
        if (::btnUndoGoal.isInitialized) {
            val prev = Prefs.previousGoal(this)
            btnUndoGoal.visibility = if (prev > 0) View.VISIBLE else View.GONE
            if (prev > 0) btnUndoGoal.text = t(
                "Revenir à l'ancien objectif (%,d pas)",
                "العودة إلى الهدف السابق (%,d خطوة)"
            ).format(prev).replace(',', ' ')
        }
    }

    private fun loadSettingsIntoUi() {
        switchWater.isChecked = Prefs.waterEnabled(this)
        btnWaterStart.text = t("Début : %02d:%02d", "البداية: %02d:%02d").format(
            Prefs.waterStartHour(this), Prefs.waterStartMinute(this)
        )
        btnWaterEnd.text = t("Fin : %02d:%02d", "النهاية: %02d:%02d").format(
            Prefs.waterEndHour(this), Prefs.waterEndMinute(this)
        )
        editWaterInterval.setText(Prefs.waterInterval(this).toString())
        switchStop.isChecked = Prefs.stopEnabled(this)
        btnStopTime.text = t("Heure choisie : %02d:%02d", "الوقت المختار: %02d:%02d").format(
            Prefs.stopHour(this), Prefs.stopMinute(this)
        )
        switchStopPre.isChecked = Prefs.stopPreEnabled(this)
        editStepGoal.setText(Prefs.stepGoal(this).toString())
        switchWeigh.isChecked = Prefs.weighEnabled(this)
        btnWeighDay.text = t("Jour : ", "اليوم: ") + dayName(Prefs.weighDay(this))
        btnWeighTime.text = t("Heure : %02d:%02d", "الوقت: %02d:%02d").format(
            Prefs.weighHour(this), Prefs.weighMinute(this)
        )
        switchProgressive.isChecked = Prefs.progressiveEnabled(this)
        editProgressiveCap.setText(Prefs.progressiveCap(this).toString())
        switchNight.isChecked = Prefs.nightEnabled(this)
        btnNightStart.text = t("Coucher : %02d:%02d", "النوم: %02d:%02d").format(
            Prefs.nightStartHour(this), Prefs.nightStartMinute(this)
        )
        btnNightEnd.text = t("Réveil : %02d:%02d", "الاستيقاظ: %02d:%02d").format(
            Prefs.nightEndHour(this), Prefs.nightEndMinute(this)
        )
        switchWeekly.isChecked = Prefs.weeklySummaryEnabled(this)
        btnWeeklyTime.text = t("Heure : %02d:%02d", "الوقت: %02d:%02d").format(
            Prefs.weeklySummaryHour(this), Prefs.weeklySummaryMinute(this)
        )
        switchWaistReminder.isChecked = Prefs.waistReminderEnabled(this)
        editHeight.setText(
            Prefs.heightCm(this).takeIf { it > 0 }?.toString() ?: ""
        )
        refreshProfileFields()
        editWeeklyGoal.setText(Prefs.weeklyStepGoal(this).toString())
        btnSleepBed.text = t("Coucher : %02d:%02d", "النوم: %02d:%02d")
           .format(sleepBedMin / 60, sleepBedMin % 60)
        btnSleepWake.text = t("Réveil : %02d:%02d", "الاستيقاظ: %02d:%02d")
           .format(sleepWakeMin / 60, sleepWakeMin % 60)
        switchWalk.isChecked = Prefs.walkEnabled(this)
        switchDriveReminder.isChecked = Prefs.driveReminderEnabled(this)
        refreshDriveBackupStatus()
        editWalkInterval.setText(Prefs.walkInterval(this).toString())
        btnWalkStart.text = t("Début : %02d:%02d", "البداية: %02d:%02d").format(
            Prefs.walkStartHour(this), Prefs.walkStartMinute(this)
        )
        btnWalkEnd.text = t("Fin : %02d:%02d", "النهاية: %02d:%02d").format(
            Prefs.walkEndHour(this), Prefs.walkEndMinute(this)
        )
    }

    private fun saveSettings() {
        val interval = editWaterInterval.text.toString().toIntOrNull()
        if (interval == null || interval!in 15..240) {
            Toast.makeText(
                this,
                t("Intervalle d'eau : entre 15 et 240 minutes.", "فاصل الماء: بين 15 و240 دقيقة."),
                Toast.LENGTH_LONG
            ).show()
            return
        }
        val goal = editStepGoal.text.toString().toIntOrNull()
        if (goal == null || goal!in 1000..30000) {
            Toast.makeText(
                this,
                t("Objectif de pas : entre 1 000 et 30 000.", "هدف الخطوات: بين 1,000 و30,000."),
                Toast.LENGTH_LONG
            ).show()
            return
        }
        val start = Prefs.waterStartHour(this) * 60 + Prefs.waterStartMinute(this)
        val end = Prefs.waterEndHour(this) * 60 + Prefs.waterEndMinute(this)
        if (end <= start) {
            Toast.makeText(
                this,
                t("L'heure de fin des rappels d'eau doit être après l'heure de début.", "يجب أن يكون وقت نهاية تنبيهات الماء بعد وقت البداية."),
                Toast.LENGTH_LONG
            ).show()
            return
        }
        val cap = editProgressiveCap.text.toString().toIntOrNull()
        if (cap == null || cap!in goal..40000) {
            Toast.makeText(
                this,
                t(
                    "Plafond progressif : entre ton objectif et 40 000 pas.",
                    "سقف الهدف التدريجي: بين هدفك و40,000 خطوة."
                ),
                Toast.LENGTH_LONG
            ).show()
            return
        }
        val walkInterval = editWalkInterval.text.toString().toIntOrNull()
        if (walkInterval == null || walkInterval!in 15..240) {
            Toast.makeText(
                this,
                t("Rappel de marche : entre 15 et 240 minutes.",
                    "تنبيه المشي: بين 15 و240 دقيقة."),
                Toast.LENGTH_LONG
            ).show()
            return
        }
        Prefs.setWalkInterval(this, walkInterval)
        Prefs.setWaterInterval(this, interval)
        Prefs.setStepGoal(this, goal)
        Prefs.setProgressiveCap(this, cap)
        afterSettingsChanged()
        Toast.makeText(this, t("Réglages enregistrés.", "تم حفظ الإعدادات."), Toast.LENGTH_SHORT).show()
    }

    private fun afterSettingsChanged() {
        Scheduler.scheduleAll(this)
        refreshAll()
    }

    private fun refreshAll() {
        refreshProfileSetup()
        refreshWater()
        refreshHealthSteps()
        refreshStepsUi(Prefs.stepsForDay(this, Prefs.todayKey()))
        refreshStopStatus()
        refreshPermissionStatus()
        if (::weightLast.isInitialized) refreshWeight()
        if (::watchHeart.isInitialized) refreshWatch()
        if (::waistLast.isInitialized) refreshWaist()
        if (::sleepLast.isInitialized) refreshSleep()
        refreshWeeklyGoal()
        Extras17.checkBadges(this)
        refreshBadges()
        StepsWidgetProvider.updateAll(this)
        refreshDriveBackupStatus()
        refreshWeekAndStreak()
        extras23.refresh()
        extras25.refresh()
        extras26.refresh()
        extras295.refresh()
        extras296.refresh()
        extras297.refresh()
        extras298.refresh()
        extras299.refresh()
        extras310.refresh()
        renderInterfaceHome()
    }

    private fun dayName(dayOfWeek: Int): String = when (dayOfWeek) {
        Calendar.MONDAY -> t("lundi", "الاثنين")
        Calendar.TUESDAY -> t("mardi", "الثلاثاء")
        Calendar.WEDNESDAY -> t("mercredi", "الأربعاء")
        Calendar.THURSDAY -> t("jeudi", "الخميس")
        Calendar.FRIDAY -> t("vendredi", "الجمعة")
        Calendar.SATURDAY -> t("samedi", "السبت")
        else -> t("dimanche", "الأحد")
    }

    private fun pickWeighDay() {
        val days = listOf(
            Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY,
            Calendar.THURSDAY, Calendar.FRIDAY, Calendar.SATURDAY,
            Calendar.SUNDAY
        )
        val labels = days.map { dayName(it).replaceFirstChar { c -> c.uppercase() } }
           .toTypedArray()
        AlertDialog.Builder(this)
           .setTitle(t("Jour de la pesée", "يوم الوزن"))
           .setItems(labels) { _, which ->
                Prefs.setWeighDay(this, days[which])
                loadSettingsIntoUi(); afterSettingsChanged()
            }
           .show()
    }

    private fun addWeight() {
        val kg = editWeight.text.toString().trim()
           .replace(',', '.').toDoubleOrNull()
        if (kg == null || kg!in 40.0..300.0) {
            Toast.makeText(
                this,
                t("Entre ton poids en kg.", "أدخل وزنك بالكلغ."),
                Toast.LENGTH_LONG
            ).show()
            return
        }
        Prefs.addWeight(this, kg)
        editWeight.text.clear()
        refreshWeight()
        Toast.makeText(this, t("Pesée enregistrée : ${formatKg(kg)} kg.", "تم تسجيل الوزن: ${formatKg(kg)} كلغ."), Toast.LENGTH_SHORT)
           .show()
    }

    /**
     * Bouton balance Xiaomi : demande l'autorisation poids (+ pas) si besoin,
     * puis importe les pesées que Mi Fitness a écrites dans Santé Connect.
     * Aucun Bluetooth direct, aucun compte dans l'application.
     */
    private fun requestScaleSync() {
        if (!HealthSteps.isAvailable(this)) {
            Toast.makeText(
                this,
                t(
                    "Données santé du téléphone indisponibles sur cet appareil. " +
                        "La saisie manuelle du poids reste possible.",
                    "بيانات صحة الهاتف غير متاحة على هذا الجهاز. " +
                        "يبقى إدخال الوزن يدويا ممكنا."
                ),
                Toast.LENGTH_LONG
            ).show()
            return
        }
        CoroutineScope(Dispatchers.Main).launch {
            val granted = try {
                HealthSteps.hasWeightPermission(this@MainActivity)
            } catch (e: Exception) {
                false
            }
            if (granted) {
                syncScale()
            } else {
                pendingScaleSync = true
                try {
                    healthPermissionLauncher.launch(HealthSteps.permissions)
                } catch (e: Exception) {
                    pendingScaleSync = false
                    openHealthConnectSettings("${e.javaClass.simpleName} : ${e.message}")
                }
            }
        }
    }

    private fun syncScale() {
        CoroutineScope(Dispatchers.Main).launch {
            try {
                if (!HealthSteps.hasWeightPermission(this@MainActivity)) {
                    Toast.makeText(
                        this@MainActivity,
                        t(
                            "Autorise « Santé » à lire le poids dans les données santé du téléphone, " +
                                "puis touche à nouveau le bouton.",
                            "اسمح لـ«صحة» بقراءة الوزن في بيانات صحة الهاتف، " +
                                "ثم اضغط الزر مرة أخرى."
                        ),
                        Toast.LENGTH_LONG
                    ).show()
                    return@launch
                }
                val incoming = withContext(Dispatchers.IO) {
                    HealthSteps.weightsLast90Days(this@MainActivity)
                }
                val imported = Prefs.importWeights(this@MainActivity, incoming)
                refreshWeight()
                refreshWeekAndStreak()
                val last = Prefs.weightEntries(this@MainActivity).lastOrNull()
                val message = when {
                    incoming.isEmpty() -> t(
                        "Aucune pesée trouvée dans les données santé du téléphone. Vérifie dans Mi Fitness " +
                            "que la synchronisation avec les données santé du téléphone est activée " +
                            "et que le poids est autorisé, pèse-toi, puis réessaie.",
                        "لم يتم العثور على أي قياس وزن في بيانات صحة الهاتف. تحقق في Mi Fitness " +
                            "من تفعيل المزامنة مع بيانات صحة الهاتف والسماح بالوزن، " +
                            "ثم زِن نفسك وحاول مرة أخرى."
                    )
                    imported == 0 -> t(
                        "Balance déjà à jour : aucune nouvelle pesée. " +
                            "Dernier poids : ${last?.let { formatKg(it.second) }?: "—"} kg.",
                        "الميزان محدّث بالفعل: لا قياس جديد. " +
                            "آخر وزن: ${last?.let { formatKg(it.second) }?: "—"} كلغ."
                    )
                    else -> t(
                        "Balance Xiaomi synchronisée : $imported pesée(s) importée(s). " +
                            "Dernier poids : ${last?.let { formatKg(it.second) }?: "—"} kg.",
                        "تمت مزامنة ميزان Xiaomi: تم استيراد $imported قياس. " +
                            "آخر وزن: ${last?.let { formatKg(it.second) }?: "—"} كلغ."
                    )
                }
                Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(
                    this@MainActivity,
                    t(
                        "Synchronisation de la balance impossible pour le moment. " +
                            "La saisie manuelle reste possible.\n" +
                            "(${e.javaClass.simpleName} : ${e.message})",
                        "مزامنة الميزان غير ممكنة حاليا. يبقى الإدخال اليدوي ممكنا.\n" +
                            "(${e.javaClass.simpleName} : ${e.message})"
                    ),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }


    /**
     * Bouton montre Kieslect : demande les autorisations FC/sommeil/SpO2
     * (+ pas et poids) si besoin, puis lit ce que l'app Kieslect/GloryFit
     * a écrit dans Santé Connect. Aucun Bluetooth, aucun compte.
     */
    private fun requestWatchSync() {
        if (!HealthSteps.isAvailable(this)) {
            Toast.makeText(
                this,
                t(
                    "Données santé du téléphone indisponibles sur cet appareil. " +
                        "Tes pas et ton poids restent synchronisés comme avant.",
                    "بيانات صحة الهاتف غير متاحة على هذا الجهاز. " +
                        "تبقى خطواتك ووزنك متزامنة كما من قبل."
                ),
                Toast.LENGTH_LONG
            ).show()
            return
        }
        CoroutineScope(Dispatchers.Main).launch {
            val granted = try {
                HealthSteps.grantedWatchPermissions(this@MainActivity)
            } catch (e: Exception) {
                emptySet()
            }
            if (granted.containsAll(HealthSteps.watchPermissions)) {
                syncWatch()
            } else {
                pendingWatchSync = true
                try {
                    healthPermissionLauncher.launch(HealthSteps.permissions)
                } catch (e: Exception) {
                    pendingWatchSync = false
                    openHealthConnectSettings("${e.javaClass.simpleName} : ${e.message}")
                }
            }
        }
    }

    private fun syncWatch() {
        CoroutineScope(Dispatchers.Main).launch {
            try {
                val granted = HealthSteps.grantedWatchPermissions(this@MainActivity)
                if (granted.isEmpty()) {
                    Toast.makeText(
                        this@MainActivity,
                        t(
                            "Autorise « Santé » à lire la fréquence cardiaque, " +
                                "le sommeil et la SpO2 dans les données santé du téléphone, " +
                                "puis touche à nouveau le bouton.",
                            "اسمح لـ«صحة» بقراءة نبض القلب والنوم وتشبع الأكسجين " +
                                "في بيانات صحة الهاتف، ثم اضغط الزر مرة أخرى."
                        ),
                        Toast.LENGTH_LONG
                    ).show()
                    refreshWatchUi()
                    return@launch
                }
                val snap = withContext(Dispatchers.IO) {
                    HealthSteps.watchLast7Days(this@MainActivity)
                }
                Prefs.saveWatchSnapshot(this@MainActivity, snap)
                refreshWatchUi()
                val found = mutableListOf<String>()
                snap.heartRateBpm?.let {
                    found.add(t("cœur $it bpm", "القلب $it نبضة/دقيقة"))
                }
                snap.lastSleep?.let {
                    found.add(
                        t(
                            "sommeil ${formatDuration(it.minutes)}",
                            "النوم ${formatDuration(it.minutes)}"
                        )
                    )
                }
                snap.spo2Percent?.let {
                    found.add(t("SpO2 ${formatPercent(it)} %", "تشبع الأكسجين ${formatPercent(it)} ٪"))
                }
                val message = if (found.isEmpty()) t(
                    "Montre synchronisée, mais pas encore de données dans les données santé du téléphone. " +
                        "Vérifie dans l'application Kieslect/GloryFit que la montre est " +
                        "connectée et que la synchronisation vers les données santé du téléphone est " +
                        "activée (fréquence cardiaque, sommeil, SpO2), puis réessaie.",
                    "تمت مزامنة الساعة، لكن لا توجد بيانات بعد في بيانات صحة الهاتف. " +
                        "تحقق في تطبيق Kieslect/GloryFit من اتصال الساعة وتفعيل " +
                        "المزامنة نحو بيانات صحة الهاتف (نبض القلب، النوم، تشبع الأكسجين)، " +
                        "ثم حاول مرة أخرى."
                ) else t(
                    "Montre Kieslect synchronisée : ${found.joinToString(", ")}.",
                    "تمت مزامنة ساعة Kieslect: ${found.joinToString("، ")}."
                )
                Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(
                    this@MainActivity,
                    t(
                        "Synchronisation de la montre impossible pour le moment. " +
                            "Tes pas et ton poids restent synchronisés comme avant.\n" +
                            "(${e.javaClass.simpleName} : ${e.message})",
                        "مزامنة الساعة غير ممكنة حاليا. " +
                            "تبقى خطواتك ووزنك متزامنة كما من قبل.\n" +
                            "(${e.javaClass.simpleName} : ${e.message})"
                    ),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    /** Relit la montre en arrière-plan si une autorisation est accordée. */
    private fun refreshWatch() {
        refreshWatchUi()
        if (!HealthSteps.isAvailable(this)) return
        CoroutineScope(Dispatchers.Main).launch {
            try {
                if (HealthSteps.grantedWatchPermissions(this@MainActivity).isNotEmpty()) {
                    val snap = withContext(Dispatchers.IO) {
                        HealthSteps.watchLast7Days(this@MainActivity)
                    }
                    Prefs.saveWatchSnapshot(this@MainActivity, snap)
                    refreshWatchUi()
                }
            } catch (e: Exception) {
                // L'affichage local déjà connu reste en place.
            }
        }
    }

    private fun formatDuration(minutes: Long): String {
        val h = minutes / 60
        val m = minutes % 60
        return if (I18n.isArabic(this)) "${h} سا %02d".format(m)
        else "${h} h %02d".format(m)
    }

    private fun formatPercent(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString()
        else "%.1f".format(java.util.Locale.FRANCE, value)

    private fun formatWatchTime(millis: Long): String {
        val cal = Calendar.getInstance().apply { timeInMillis = millis }
        val time = "%02d:%02d".format(
            cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE)
        )
        val today = Calendar.getInstance()
        val sameDay = cal.get(Calendar.YEAR) == today.get(Calendar.YEAR) &&
            cal.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR)
        if (sameDay) return t("aujourd'hui à $time", "اليوم على $time")
        val date = "%02d/%02d".format(
            cal.get(Calendar.DAY_OF_MONTH), cal.get(Calendar.MONTH) + 1
        )
        return t("le $date à $time", "يوم $date على $time")
    }

    /** Affiche les dernières valeurs connues, sans jamais inventer. */
    private fun refreshWatchUi() {
        if (!::watchHeart.isInitialized) return
        val noData = t("pas encore de données", "لا توجد بيانات بعد")
        val hr = Prefs.watchHeartRate(this)
        watchHeart.text = if (hr!= null) t(
            "❤️ Fréquence cardiaque : ${hr.first} bpm (${formatWatchTime(hr.second)})",
            "❤️ نبض القلب: ${hr.first} نبضة/دقيقة (${formatWatchTime(hr.second)})"
        ) else t(
            "❤️ Fréquence cardiaque : $noData",
            "❤️ نبض القلب: $noData"
        )
        val sleep = Prefs.watchLastSleep(this)
        watchSleep.text = if (sleep!= null) {
            val minutes = (sleep.second - sleep.first) / 60_000L
            val bed = Calendar.getInstance().apply { timeInMillis = sleep.first }
            val wake = Calendar.getInstance().apply { timeInMillis = sleep.second }
            val bedTime = "%02d:%02d".format(
                bed.get(Calendar.HOUR_OF_DAY), bed.get(Calendar.MINUTE)
            )
            val wakeTime = "%02d:%02d".format(
                wake.get(Calendar.HOUR_OF_DAY), wake.get(Calendar.MINUTE)
            )
            t(
                "😴 Sommeil de la nuit dernière : ${formatDuration(minutes)} " +
                    "(coucher $bedTime, réveil $wakeTime)",
                "😴 نوم الليلة الماضية: ${formatDuration(minutes)} " +
                    "(النوم $bedTime، الاستيقاظ $wakeTime)"
            )
        } else t(
            "😴 Sommeil de la nuit dernière : $noData",
            "😴 نوم الليلة الماضية: $noData"
        )
        val spo2 = Prefs.watchSpo2(this)
        watchSpo2.text = if (spo2!= null) t(
            "🫧 SpO2 : ${formatPercent(spo2.first)} % (${formatWatchTime(spo2.second)})",
            "🫧 تشبع الأكسجين: ${formatPercent(spo2.first)} ٪ (${formatWatchTime(spo2.second)})"
        ) else t(
            "🫧 SpO2 : $noData",
            "🫧 تشبع الأكسجين: $noData"
        )
        val lines = StringBuilder(t("7 derniers jours :\n", "آخر 7 أيام:\n"))
        for (daysAgo in 0..6) {
            val dayKey = Prefs.dayKey(daysAgo)
            val avg = Prefs.watchHeartRateAvgForDay(this, dayKey)
            val sleepMin = Prefs.watchSleepMinutesForDay(this, dayKey)
            val label = if (daysAgo == 0) t("Aujourd'hui", "اليوم")
            else Prefs.dayLabel(this, daysAgo)
            val hrText = if (avg > 0) t("cœur moy. $avg bpm", "القلب بمعدل $avg")
            else "—"
            val sleepText = if (sleepMin > 0)
                t("sommeil ${formatDuration(sleepMin)}", "النوم ${formatDuration(sleepMin)}")
            else "—"
            lines.append("• ").append(label).append(" : ")
               .append(hrText).append(" • ").append(sleepText).append("\n")
        }
        watchHistory.text = lines.toString().trim()
    }

    private fun formatKg(kg: Double): String =
        "%.1f".format(java.util.Locale.FRANCE, kg)

    /** Remplit les champs profil sans écraser une saisie en cours. */
    private fun refreshProfileFields() {
        if (!::editProfileSetupStart.isInitialized) return
        val start = Prefs.startWeightKg(this)?.let { formatKg(it) } ?: ""
        val target = Prefs.targetWeightKg(this)?.let { formatKg(it) } ?: ""
        val height = Prefs.heightCm(this).takeIf { it > 0 }?.toString() ?: ""
        listOf(
            editProfileSetupStart to start, editProfileValuesStart to start,
            editProfileSetupTarget to target, editProfileValuesTarget to target,
            editProfileSetupHeight to height, editProfileValuesHeight to height
        ).forEach { (edit, value) ->
            if (!edit.hasFocus()) edit.setText(value)
        }
        if (::editHeight.isInitialized && !editHeight.hasFocus()) {
            editHeight.setText(height)
        }
    }

    /** Carte de première configuration : visible tant que le profil est incomplet. */
    private fun refreshProfileSetup() {
        val card = findViewById<View>(R.id.cardProfileSetup) ?: return
        val complete = Prefs.profileComplete(this)
        card.visibility = if (complete || currentTab != "home") {
            View.GONE
        } else View.VISIBLE
        refreshProfileFields()
        val start = Prefs.startWeightKg(this)
        val target = Prefs.targetWeightKg(this)
        val height = Prefs.heightCm(this)
        findViewById<TextView>(R.id.txtProfileValuesStatus)?.text =
            if (complete && start != null && target != null) t(
                "Profil actuel : départ ${formatKg(start)} kg, " +
                    "objectif ${formatKg(target)} kg, taille $height cm.",
                "الملف الحالي: البداية ${formatKg(start)} كلغ، " +
                    "الهدف ${formatKg(target)} كلغ، الطول $height سم."
            ) else t(
                "Profil incomplet : indique départ, objectif et taille.",
                "الملف غير مكتمل: أدخل البداية والهدف والطول."
            )
    }

    private fun saveProfileValues(
        startEdit: EditText, targetEdit: EditText, heightEdit: EditText,
        statusId: Int
    ) {
        val start = startEdit.text.toString().trim()
            .replace(',', '.').toDoubleOrNull()
        val target = targetEdit.text.toString().trim()
            .replace(',', '.').toDoubleOrNull()
        val height = heightEdit.text.toString().trim().toIntOrNull() ?: 0
        if (!ProfileLogic.isValid(start, target, height)) {
            val msg = t(
                "Vérifie les valeurs : poids de départ et objectif " +
                    "entre 30 et 400 kg, objectif plus bas que le " +
                    "départ, taille entre 100 et 250 cm.",
                "تحقق من القيم: وزن البداية والهدف بين 30 و400 كلغ، " +
                    "الهدف أقل من البداية، والطول بين 100 و250 سم."
            )
            findViewById<TextView>(statusId)?.text = msg
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            return
        }
        Prefs.saveProfile(this, start!!, target!!, height)
        val msg = t(
            "✅ Profil enregistré : de ${formatKg(start)} kg vers " +
                "${formatKg(target)} kg, taille $height cm.",
            "✅ تم حفظ الملف: من ${formatKg(start)} إلى " +
                "${formatKg(target)} كلغ، الطول $height سم."
        )
        findViewById<TextView>(statusId)?.text = msg
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        applyLanguage()
        refreshAll()
        // applyLanguage/refreshAll ont pu masquer la carte de
        // configuration : le message reste visible en toast et
        // dans Profil.
        findViewById<TextView>(R.id.txtProfileValuesStatus)?.text = msg
    }

    private fun refreshWeight() {
        val entries = Prefs.weightEntries(this)
        val startW = Prefs.startWeightKg(this)
        val targetW = Prefs.targetWeightKg(this)
        val height = Prefs.heightCm(this)
        weightChart.setEntries(entries, targetW, startW)
        // Barre de progression sur la route de l'utilisateur.
        val range = if (startW != null && targetW != null)
            (startW - targetW).coerceAtLeast(0.1) else 1.0
        weightProgress.max = (range * 10).toInt().coerceAtLeast(1)
        if (entries.isEmpty()) {
            weightLast.text = t("Pas encore de pesée", "لا قياس وزن بعد")
            weightProgressText.text = if (startW != null && targetW != null) t(
                "Départ : ${ProfileLogic.formatKg(startW)} kg — " +
                    "Objectif : ${ProfileLogic.formatKg(targetW)} kg",
                "البداية: ${ProfileLogic.formatKg(startW)} كلغ — " +
                    "الهدف: ${ProfileLogic.formatKg(targetW)} كلغ"
            ) else t(
                "Indique ton poids de départ et ton objectif dans la " +
                    "carte de configuration (Accueil) ou dans Profil.",
                "أدخل وزن البداية وهدفك في بطاقة الإعداد (الرئيسية) " +
                    "أو في الملف الشخصي."
            )
            weightProgress.progress = 0
            weightHistory.text = t(
                "Entre ton poids ci-dessous pour commencer le suivi.",
                "أدخل وزنك أدناه لبدء المتابعة."
            )
            if (::weightSource.isInitialized) weightSource.text = t(
                "Source : saisie manuelle ou balance connectée synchronisée.",
                "المصدر: إدخال يدوي أو ميزان متصل متزامن."
            )
            if (::txtBmi.isInitialized) txtBmi.text = when {
                height <= 0 -> t(
                    "IMC : indique ta taille pour le calculer.",
                    "مؤشر كتلة الجسم: أدخل طولك لحسابه."
                )
                else -> t(
                    "IMC : entre une pesée pour le calculer (taille $height cm).",
                    "مؤشر كتلة الجسم: أدخل قياس وزن لحسابه (الطول $height سم)."
                )
            }
            return
        }
        val last = entries.last().second
        val lost = if (startW != null) startW - last
            else entries.first().second - last
        val remaining = if (targetW != null)
            (last - targetW).coerceAtLeast(0.0) else null
        weightLast.text = t("${formatKg(last)} kg", "${formatKg(last)} كلغ")
        weightProgressText.text = when {
            startW == null || targetW == null || remaining == null -> t(
                "Indique ton poids de départ et ton objectif dans la " +
                    "carte de configuration (Accueil) ou dans Profil " +
                    "pour suivre ta route.",
                "أدخل وزن البداية وهدفك في بطاقة الإعداد (الرئيسية) " +
                    "أو في الملف الشخصي لمتابعة طريقك."
            )
            last <= targetW -> t(
                "Objectif atteint : ${formatKg(lost)} kg perdus depuis " +
                    "${ProfileLogic.formatKg(startW)} kg. Bravo!",
                "تحقق الهدف: خسرت ${formatKg(lost)} كلغ من " +
                    "${ProfileLogic.formatKg(startW)} كلغ. أحسنت!"
            )
            lost > 0 -> t(
                "${formatKg(lost)} kg perdus depuis " +
                    "${ProfileLogic.formatKg(startW)} kg — plus que " +
                    "${formatKg(remaining)} kg vers les " +
                    "${ProfileLogic.formatKg(targetW)} kg.",
                "خسرت ${formatKg(lost)} كلغ من " +
                    "${ProfileLogic.formatKg(startW)} كلغ — بقي " +
                    "${formatKg(remaining)} كلغ نحو " +
                    "${ProfileLogic.formatKg(targetW)} كلغ."
            )
            else -> t(
                "Départ : ${ProfileLogic.formatKg(startW)} kg — " +
                    "Objectif : ${ProfileLogic.formatKg(targetW)} kg " +
                    "(${formatKg(remaining)} kg à perdre).",
                "البداية: ${ProfileLogic.formatKg(startW)} كلغ — " +
                    "الهدف: ${ProfileLogic.formatKg(targetW)} كلغ " +
                    "(${formatKg(remaining)} كلغ للخسارة)."
            )
        }
        weightProgress.progress =
            (ProfileLogic.routeFraction(last, startW, targetW) *
                weightProgress.max).toInt()
        if (::weightSource.isInitialized) {
            weightSource.text =
                if (Prefs.weightSource(this, entries.last().first) ==
                    Prefs.SOURCE_XIAOMI
                ) t("Source : balance connectée", "المصدر: ميزان متصل")
                else t("Source : saisie manuelle", "المصدر: إدخال يدوي")
        }
        if (::txtBmi.isInitialized) {
            txtBmi.text = when {
                height <= 0 -> t(
                    "IMC : indique ta taille ci-dessous pour le calculer.",
                    "مؤشر كتلة الجسم: أدخل طولك أسفله لحسابه."
                )
                targetW != null -> {
                    val bmi = Extras17.bmi(last, height)
                    val bmiGoal = Extras17.bmi(targetW, height)
                    t(
                        "IMC : %.1f (%s) pour %d cm — à %s kg, IMC %.1f (%s). " +
                            "Repère, pas un diagnostic.",
                        "مؤشر كتلة الجسم: %.1f (%s) لطول %d سم — عند %s كلغ، " +
                            "المؤشر %.1f (%s). معلم، وليس تشخيصا."
                    ).format(
                        java.util.Locale.FRANCE, bmi,
                        Extras17.bmiZone(this, bmi), height,
                        ProfileLogic.formatKg(targetW), bmiGoal,
                        Extras17.bmiZone(this, bmiGoal)
                    )
                }
                else -> {
                    val bmi = Extras17.bmi(last, height)
                    t(
                        "IMC : %.1f (%s) pour %d cm. Repère, pas un diagnostic.",
                        "مؤشر كتلة الجسم: %.1f (%s) لطول %d سم. معلم، وليس تشخيصا."
                    ).format(
                        java.util.Locale.FRANCE, bmi,
                        Extras17.bmiZone(this, bmi), height
                    )
                }
            }
        }
        val lines = StringBuilder(t("Historique des pesées :\n", "سجل قياسات الوزن:\n"))
        entries.reversed().take(10).forEach { (date, kg) ->
            val parts = date.split("-")
            val label = if (parts.size == 3)
                "${parts[2]}/${parts[1]}/${parts[0]}" else date
            lines.append("• ").append(label).append(" : ")
                .append(formatKg(kg)).append(t(" kg", " كلغ"))
            if (Prefs.weightSource(this, date) == Prefs.SOURCE_XIAOMI) {
                lines.append(t(" (balance connectée)", " (ميزان متصل)"))
            }
            lines.append("\n")
        }
        weightHistory.text = lines.toString().trim()
    }


    private fun addWaist() {
        val cm = editWaist.text.toString().trim()
           .replace(',', '.').toDoubleOrNull()
        if (cm == null || cm!in 50.0..250.0) {
            Toast.makeText(
                this,
                t("Entre ton tour de taille en cm.",
                    "أدخل محيط خصرك بالسم."),
                Toast.LENGTH_LONG
            ).show()
            return
        }
        Prefs.addWaist(this, cm)
        editWaist.text.clear()
        refreshWaist()
        Extras17.checkBadges(this); refreshBadges()
        Toast.makeText(
            this,
            t("Tour de taille enregistré : ${formatKg(cm)} cm.",
                "تم تسجيل محيط الخصر: ${formatKg(cm)} سم."),
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun refreshWaist() {
        if (!::waistLast.isInitialized) return
        val entries = Prefs.waistEntries(this)
        waistChart.emptyLabel = t(
            "Aucune mesure pour le moment.", "لا قياس بعد."
        )
        waistChart.setEntries(entries, null)
        if (entries.isEmpty()) {
            waistLast.text = t("Pas encore de mesure", "لا قياس بعد")
            waistVariation.text = t(
                "Mesure ton tour de taille une fois par semaine, le même jour " +
                    "que la pesée. Même si la balance ne bouge pas, il baisse souvent.",
                "قِس محيط خصرك مرة في الأسبوع، في نفس يوم الوزن. " +
                    "حتى لو لم يتحرك الميزان، غالبا ينقص."
            )
            waistHistory.text = ""
            return
        }
        val first = entries.first().second
        val last = entries.last().second
        val diff = last - first
        waistLast.text = t("${formatKg(last)} cm", "${formatKg(last)} سم")
        waistVariation.text = when {
            entries.size == 1 -> t(
                "Première mesure : ${formatKg(first)} cm. La variation " +
                    "apparaîtra à la prochaine mesure.",
                "أول قياس: ${formatKg(first)} سم. سيظهر الفرق في القياس القادم."
            )
            diff < 0 -> t(
                "${formatKg(-diff)} cm de moins depuis le début " +
                    "(${formatKg(first)} cm). Bravo!",
                "${formatKg(-diff)} سم أقل منذ البداية (${formatKg(first)} سم). أحسنت!"
            )
            diff > 0 -> t(
                "${formatKg(diff)} cm de plus depuis le début " +
                    "(${formatKg(first)} cm). On continue, un jour à la fois.",
                "${formatKg(diff)} سم أكثر منذ البداية (${formatKg(first)} سم). " +
                    "نواصل، يوما بعد يوم."
            )
            else -> t(
                "Stable depuis le début (${formatKg(first)} cm).",
                "ثابت منذ البداية (${formatKg(first)} سم)."
            )
        }
        val lines = StringBuilder(t("Historique :\n", "السجل:\n"))
        entries.reversed().take(10).forEach { (date, cm) ->
            val parts = date.split("-")
            val label = if (parts.size == 3)
                "${parts[2]}/${parts[1]}/${parts[0]}" else date
            lines.append("• ").append(label).append(" : ")
               .append(formatKg(cm)).append(t(" cm", " سم")).append("\n")
        }
        waistHistory.text = lines.toString().trim()
    }

    private fun saveHeight() {
        val v = editHeight.text.toString().toIntOrNull()
        if (v == null || v !in 100..250) {
            Toast.makeText(
                this,
                t("Entre ta taille en cm (entre 100 et 250).",
                    "أدخل طولك بالسم (بين 100 و250)."),
                Toast.LENGTH_LONG
            ).show()
            return
        }
        Prefs.setHeightCm(this, v)
        refreshAll()
        Toast.makeText(
            this, t("Taille enregistrée : $v cm.", "تم تسجيل الطول: $v سم."),
            Toast.LENGTH_SHORT
        ).show()
    }

    /** Sommeil : montre Kieslect si connue, sinon saisie manuelle. */
    private fun refreshSleep() {
        if (!::sleepLast.isInitialized) return
        fun minutesFor(dayKey: String): Pair<Long, Boolean>? {
            val watch = Prefs.watchSleepMinutesForDay(this, dayKey)
            if (watch > 0) return watch to true
            val manual = Prefs.manualSleepMinutes(this, dayKey)
            if (manual > 0) return manual to false
            return null
        }
        val lastNight = minutesFor(Prefs.todayKey())
           ?: minutesFor(Prefs.dayKey(1))
        sleepLast.text = if (lastNight!= null) t(
            "Nuit dernière : ${formatDuration(lastNight.first)}" +
                if (lastNight.second) " (montre Kieslect)" else " (saisie manuelle)",
            "الليلة الماضية: ${formatDuration(lastNight.first)}" +
                if (lastNight.second) " (ساعة Kieslect)" else " (إدخال يدوي)"
        ) else t(
            "Nuit dernière : pas encore de données. Ta montre Kieslect la " +
                "remplira, ou saisis ton coucher et ton réveil ci-dessous.",
            "الليلة الماضية: لا توجد بيانات بعد. ستملؤها ساعة Kieslect، " +
                "أو أدخل وقت نومك واستيقاظك أدناه."
        )
        val known = (0..6).mapNotNull { minutesFor(Prefs.dayKey(it))?.first }
        sleepAverage.text = if (known.isNotEmpty()) t(
            "Moyenne sur ${known.size} nuit(s) : " +
                formatDuration(known.sum() / known.size),
            "المعدل على ${known.size} ليلة: " +
                formatDuration(known.sum() / known.size)
        ) else ""
        val lines = StringBuilder(t("7 derniers jours :\n", "آخر 7 أيام:\n"))
        for (daysAgo in 0..6) {
            val label = if (daysAgo == 0) t("Aujourd'hui", "اليوم")
            else Prefs.dayLabel(this, daysAgo)
            val value = minutesFor(Prefs.dayKey(daysAgo))
            lines.append("• ").append(label).append(" : ")
               .append(
                    if (value!= null) formatDuration(value.first) +
                        if (value.second) " ⌚" else " ✍️"
                    else "—"
                )
               .append("\n")
        }
        sleepHistory.text = lines.toString().trim()
    }

    private fun refreshWeeklyGoal() {
        if (!::txtWeeklyGoal.isInitialized) return
        val goal = Prefs.weeklyStepGoal(this)
        val done = Extras17.weekSteps(this)
        weeklyGoalProgress.max = goal
        weeklyGoalProgress.progress = done.coerceAtMost(goal)
        txtWeeklyGoal.text = if (done >= goal) t(
            "🎯 Objectif de la semaine atteint : %,d / %,d pas. Bravo!",
            "🎯 تحقق هدف الأسبوع: %,d / %,d خطوة. أحسنت!"
        ).format(done, goal).replace(',', ' ')
        else t(
            "🎯 Objectif de la semaine : %,d / %,d pas (plus que %,d).",
            "🎯 هدف الأسبوع: %,d / %,d خطوة (بقي %,d)."
        ).format(done, goal, goal - done).replace(',', ' ')
    }

    private fun refreshBadges() {
        if (!::txtBadges.isInitialized) return
        val earned = Prefs.earnedBadges(this)
        val weightEntries = Prefs.weightEntries(this)
        val startW = Prefs.startWeightKg(this)
            ?: weightEntries.firstOrNull()?.second
        val lastW = weightEntries.lastOrNull()?.second
        val stars = if (startW != null && lastW != null)
            (startW - lastW).toInt().coerceAtLeast(0) else 0
        val lines = StringBuilder()
        if (stars > 0) lines.append(
            t("⭐ Étoiles kilos perdus : $stars\n", "⭐ نجوم الكيلوغرامات المفقودة: $stars\n")
        )
        lines.append(t("Obtenus :\n", "المحصل عليها:\n"))
        var anyEarned = false
        for (badge in Extras17.badges(this)) {
            val date = earned[badge.id]?: continue
            anyEarned = true
            val parts = date.split("-")
            val label = if (parts.size == 3) "${parts[2]}/${parts[1]}" else date
            lines.append(badge.emoji).append(" ")
               .append(t(badge.fr, badge.ar))
               .append(" (").append(label).append(")\n")
        }
        if (!anyEarned) lines.append(
            t("Aucun pour le moment, ça vient!\n", "لا شيء بعد، سيأتي!\n")
        )
        val upcoming = Extras17.badges(this).filter { it.id!in earned }
        if (upcoming.isNotEmpty()) {
            lines.append(t("À venir :\n", "القادمة:\n"))
            for (badge in upcoming) {
                lines.append("🔒 ").append(badge.emoji).append(" ")
                   .append(t(badge.fr, badge.ar)).append("\n")
            }
        }
        txtBadges.text = lines.toString().trim()
    }

    private fun refreshWater() {
        val count = Prefs.waterCountToday(this)
        if (::waterDrops.isInitialized) waterDrops.setCount(count)
        waterToday.text = if (I18n.isArabic(this)) "$count كأس" else if (count <= 1) "$count verre" else "$count verres"
        waterNext.text = Scheduler.nextWaterText(this)
        StepsWidgetProvider.updateAll(this)
    }

    private fun refreshStepsUi(steps: Int, healthDays: List<Long>? = null) {
        val goal = Prefs.effectiveStepGoal(this)
        if (::stepsRing.isInitialized) stepsRing.setData(steps, goal)
        stepsGoalText.text = t("Objectif : %,d pas", "الهدف: %,d خطوة").format(goal).replace(',', ' ')
        stepsProgress.max = goal
        if (steps < 0) {
            stepsToday.text = t("— pas", "— خطوة")
            stepsProgress.progress = 0
        } else {
            stepsToday.text = t("%,d pas", "%,d خطوة").format(steps).replace(',', ' ')
            stepsProgress.progress = steps.coerceAtMost(goal)
        }
        if (::stepsCalories.isInitialized) {
            val weight = Prefs.weightEntries(this).lastOrNull()?.second
                ?: Prefs.startWeightKg(this)
            stepsCalories.text = if (steps > 0 && weight != null) t(
                "🔥 Calories brûlées (estimation) : ~%,d kcal",
                "🔥 السعرات المحروقة (تقدير): ~%,d سعرة"
            ).format(Extras17.caloriesEstimate(steps, weight)).replace(',', ' ')
            else t(
                "🔥 Calories brûlées (estimation) : —",
                "🔥 السعرات المحروقة (تقدير): —"
            )
        }
        val lines = StringBuilder(t("7 derniers jours :\n", "آخر 7 أيام:\n"))
        for (daysAgo in 0..6) {
            val value = healthDays?.getOrNull(daysAgo)?.toInt()
               ?: Prefs.stepsForDay(this, Prefs.dayKey(daysAgo))
            val label = if (daysAgo == 0) t("Aujourd'hui", "اليوم") else Prefs.dayLabel(this, daysAgo)
            lines.append("• ").append(label).append(" : ")
               .append(if (value < 0) "—" else t("%,d pas", "%,d خطوة").format(value).replace(',', ' '))
               .append("\n")
        }
        stepsHistory.text = lines.toString().trim()
    }

    private fun refreshStopStatus() {
        val h = Prefs.stopHour(this)
        val m = Prefs.stopMinute(this)
        stopTimeText.text = "%02d:%02d".format(h, m)
        if (!Prefs.stopEnabled(this)) {
            stopStatus.text = t("Rappel désactivé.", "التنبيه معطل.")
            return
        }
        val now = Calendar.getInstance()
        val stop = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val diffMinutes = (stop.timeInMillis - now.timeInMillis) / 60_000L
        stopStatus.text = when {
            diffMinutes > 60 -> t(
                "Il reste ${diffMinutes / 60} h %02d avant l'arrêt.",
                "بقي ${diffMinutes / 60} سا %02d قبل التوقف."
            ).format(diffMinutes % 60)
            diffMinutes > 0 -> t(
                "Il reste $diffMinutes minute(s) avant l'arrêt.",
                "بقي $diffMinutes دقيقة قبل التوقف."
            )
            diffMinutes == 0L -> t(
                "C'est maintenant : on arrête de manger.",
                "الآن: نتوقف عن الأكل."
            )
            else -> t(
                "L'heure d'arrêt est passée pour aujourd'hui. Prochain rappel demain à %02d:%02d.",
                "فات وقت التوقف لهذا اليوم. التنبيه القادم غدا على %02d:%02d."
            ).format(h, m)
        }
    }

    private fun hasActivityPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) ==
            PackageManager.PERMISSION_GRANTED

    private fun hasNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun refreshPermissionStatus() {
        val yes = t("oui", "نعم"); val no = t("non", "لا")
        val notif = if (hasNotificationPermission()) yes else no
        val activity = if (hasActivityPermission()) yes else no
        val exact = if (Scheduler.canScheduleExact(this)) yes else no
        permissionStatus.text = t(
            "Notifications : $notif\nCompteur de pas : $activity\nRappels à l'heure exacte : $exact",
            "الإشعارات: $notif\nعدّاد الخطوات: $activity\nالتنبيهات في الوقت الدقيق: $exact"
        )
        btnActivityPermission.visibility =
            if (hasActivityPermission() && stepSensor!= null) View.GONE else View.VISIBLE
    }

    private fun requestActivityPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&!hasActivityPermission()) {
            requestPermissions(arrayOf(Manifest.permission.ACTIVITY_RECOGNITION), 3001)
        } else {
            startStepSensor()
            refreshAll()
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
           !hasNotificationPermission()
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 3002)
        } else {
            Toast.makeText(this, t("Notifications déjà autorisées.", "الإشعارات مسموح بها بالفعل."), Toast.LENGTH_SHORT).show()
        }
    }

    private fun openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
           !Scheduler.canScheduleExact(this)
        ) {
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                        Uri.parse("package:$packageName")
                    )
                )
            } catch (e: Exception) {
                Toast.makeText(
                    this,
                    t("Ouvre les réglages Android > Applications > Santé > Alarmes et rappels.", "افتح إعدادات أندرويد > التطبيقات > صحة > المنبهات والتنبيهات."),
                    Toast.LENGTH_LONG
                ).show()
            }
        } else {
            Toast.makeText(this, t("Rappels à l'heure exacte déjà autorisés.", "التنبيهات في الوقت الدقيق مسموح بها بالفعل."), Toast.LENGTH_SHORT).show()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 3001) startStepSensor()
        if (requestCode == 3101) {
            extras310.onCameraPermission(
                grantResults.firstOrNull() ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED
            )
            return
        }
        refreshAll()
    }

    private fun startStepSensor() {
        val sensor = stepSensor
        when {
            sensor == null -> {
                stepsStatus.text = t(
                    "Ce téléphone n'a pas de capteur de pas. Les rappels d'eau et d'arrêt de manger fonctionnent quand même.",
                    "هذا الهاتف ليس فيه مستشعر خطوات. تنبيهات الماء والتوقف عن الأكل تعمل رغم ذلك."
                )
                btnActivityPermission.visibility = View.GONE
            }
           !hasActivityPermission() -> {
                stepsStatus.text = t(
                    "Autorise « Activité physique » pour compter tes pas. Sans ça, aucun pas ne sera compté.",
                    "اسمح بـ«النشاط البدني» لحساب خطواتك. بدون ذلك لن تُحسب أي خطوة."
                )
                btnActivityPermission.visibility = View.VISIBLE
            }
            else -> {
                stepsStatus.text = t(
                    "Le compteur compte seulement quand tu portes ton téléphone.",
                    "العدّاد يحسب فقط عندما تحمل هاتفك."
                )
                btnActivityPermission.visibility = View.GONE
                try {
                    sensorManager?.registerListener(
                        this, sensor, SensorManager.SENSOR_DELAY_NORMAL
                    )
                } catch (e: Exception) {
                    stepsStatus.text = t(
                        "Le capteur de pas n'a pas pu démarrer. Ferme et rouvre l'application.",
                        "تعذر تشغيل مستشعر الخطوات. أغلق التطبيق وأعد فتحه."
                    )
                }
            }
        }
    }

    private fun requestHealthConnect() {
        if (!HealthSteps.isAvailable(this)) {
            openHealthConnectSettings(
                t("Données santé du téléphone indisponibles sur cet appareil", "بيانات صحة الهاتف غير متاحة على هذا الجهاز")
            )
            return
        }
        try {
            healthPermissionLauncher.launch(HealthSteps.permissions)
        } catch (e: Exception) {
            openHealthConnectSettings("${e.javaClass.simpleName} : ${e.message}")
        }
    }

    /**
     * Repli : ouvrir directement les réglages Santé Connect pour autoriser
     * « Santé » à lire les pas à la main. Le bouton mène toujours
     * quelque part d'utile, jamais à un simple message.
     */
    private fun openHealthConnectSettings(technicalError: String) {
        val candidates = listOf(
            // Écran de gestion des données/autorisations Santé Connect
            runCatching { HealthConnectClient.getHealthConnectManageDataIntent(this) }
               .getOrNull(),
            // Réglages Santé Connect (action officielle, selon la version d'Android)
            Intent(
                if (Build.VERSION.SDK_INT >= 34) {
                    "android.health.connect.action.HEALTH_HOME_SETTINGS"
                } else {
                    "androidx.health.ACTION_HEALTH_CONNECT_SETTINGS"
                }
            ),
            // Autorisations santé de cette application (Android 14+)
            Intent("android.health.connect.action.MANAGE_HEALTH_PERMISSIONS")
               .putExtra(Intent.EXTRA_PACKAGE_NAME, packageName),
            // Application Santé Connect elle-même
            packageManager.getLaunchIntentForPackage(
                "com.google.android.apps.healthdata"
            )
        )
        for (intent in candidates) {
            if (intent == null) continue
            try {
                startActivity(intent)
                Toast.makeText(
                    this,
                    t("Autorise « Santé » à lire les pas, puis reviens dans l'application.", "اسمح لـ«صحة» بقراءة الخطوات، ثم عد إلى التطبيق."),
                    Toast.LENGTH_LONG
                ).show()
                return
            } catch (e: Exception) {
                // on essaie le candidat suivant
            }
        }
        openGoogleFit(technicalError)
    }

    /** Deuxième repli : ouvrir Google Fit si elle est installée. */
    private fun openGoogleFit(technicalError: String) {
        val fitIntent = packageManager.getLaunchIntentForPackage(
            "com.google.android.apps.fitness"
        )
        if (fitIntent!= null) {
            try {
                startActivity(fitIntent)
                Toast.makeText(
                    this,
                    t(
                        "Dans Google Fit : Paramètres > synchronisation des données santé, " +
                            "puis reviens toucher le bouton dans Santé.",
                        "في Google Fit: الإعدادات > المزامنة مع بيانات صحة الهاتف، " +
                            "ثم عد واضغط الزر في صحة."
                    ),
                    Toast.LENGTH_LONG
                ).show()
                return
            } catch (e: Exception) {
                // on tombe sur le message final ci-dessous
            }
        }
        Toast.makeText(
            this,
            t(
                "Synchronisation impossible pour le moment. " +
                    "Le compteur du téléphone reste utilisé.\n($technicalError)",
                "المزامنة غير ممكنة حاليا. يبقى عدّاد الهاتف مستعملا.\n($technicalError)"
            ),
            Toast.LENGTH_LONG
        ).show()
    }

    private fun refreshHealthSteps() {
        if (!::stepsSource.isInitialized ||!::btnHealthConnect.isInitialized) return
        if (!HealthSteps.isAvailable(this)) {
            healthActive = false
            stepsSource.text = t("Source : compteur du téléphone depuis l'installation", "المصدر: عدّاد الهاتف منذ التثبيت")
            // Bouton laissé visible : il mène aux réglages Santé Connect / Google Fit.
            btnHealthConnect.visibility = View.VISIBLE
            btnHealthConnect.text = t("Synchroniser avec Google Fit", "المزامنة مع Google Fit")
            return
        }
        CoroutineScope(Dispatchers.Main).launch {
            try {
                if (HealthSteps.hasPermission(this@MainActivity)) {
                    val days = withContext(Dispatchers.IO) {
                        HealthSteps.stepsLast7Days(this@MainActivity)
                    }
                    healthActive = true
                    Prefs.setHealthStepsToday(this@MainActivity, days.first())
                    days.forEachIndexed { daysAgo, value ->
                        Prefs.setHealthStepsForDay(
                            this@MainActivity, Prefs.dayKey(daysAgo), value
                        )
                    }
                    Scheduler.checkProgressiveGoal(this@MainActivity)
                    loadSettingsIntoUi()
                    stepsSource.text = t("Source : Google Fit", "المصدر: Google Fit")
                    btnHealthConnect.text = t("Pas synchronisés avec Google Fit ✓", "تمت مزامنة الخطوات مع Google Fit ✓")
                    refreshStepsUi(days.first().toInt(), days)
                    refreshWeekAndStreak()
                } else {
                    healthActive = false
                    stepsSource.text = t("Source : compteur du téléphone depuis l'installation", "المصدر: عدّاد الهاتف منذ التثبيت")
                    btnHealthConnect.visibility = View.VISIBLE
                    btnHealthConnect.text = t("Synchroniser avec Google Fit", "المزامنة مع Google Fit")
                }
            } catch (e: Exception) {
                healthActive = false
                stepsSource.text = t("Source : compteur du téléphone depuis l'installation", "المصدر: عدّاد الهاتف منذ التثبيت")
            }
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        val total = event?.values?.firstOrNull()?.toLong()?: return
        val steps = Prefs.onSensorTotal(this, total)
        if (!healthActive) refreshStepsUi(steps)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
