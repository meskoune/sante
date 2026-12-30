# Santé / صحة

Application Android personnelle de suivi santé, en français et en arabe
(RTL), qui fonctionne d'abord **hors ligne et sans compte** : poids et
route vers ton objectif par paliers, eau, pas, repas, calories et macros
en douceur, jeûne intermittent et Ramadan, sommeil, tension, glycémie,
sport, mensurations, rappels et résumé de la semaine.

Au premier lancement, tu indiques **ton** poids de départ, **ton** poids
objectif et **ta** taille. L'application démarre vide : aucune donnée,
aucun objectif et aucune ville ne sont pré-remplis. La route, les
paliers, les badges et les prévisions suivent ton profil, modifiable à
tout moment dans Profil.

| Accueil Essentiel (Nuit) | Accueil Essentiel (clair) | Première configuration |
|---|---|---|
| ![Accueil Essentiel thème Nuit, données fictives](screenshots/accueil-essentiel-nuit-390dp.png) | ![Accueil Essentiel thème clair, données fictives](screenshots/accueil-essentiel-bleu-390dp.png) | ![État vide et configuration du profil](screenshots/configuration-profil-nuit-390dp.png) |

## Nouveautés v3.2.0 (depuis la v3.0.0)

- **Défi doux 14 jours** (v3.1.0, dans Activité → Bouger) : 7 séances
  progressives sur 14 jours, exercices doux à la maison (squats vers une
  chaise, pompes au mur/table, planche sur les genoux, chaise au mur,
  fentes assistées, marche basse), chacun avec un **GIF de démonstration
  hors ligne** intégré à l'app, minuteurs et repos guidés.
- **Compteur caméra de pompes** (v3.1.0, optionnel) : compte les pompes
  par la caméra, **analyse sur l'appareil uniquement — aucune image
  n'est enregistrée, stockée ni envoyée**. Compteur manuel toujours
  disponible en secours. Nouvelle permission **Caméra**, demandée
  uniquement au lancement de ce mode.
- **Android 16 / API 36** (v3.2.0) : `compileSdk`/`targetSdk` 36 et
  affichage bord à bord corrigé (en-tête et navigation non coupés,
  clavier pris en compte).
- Mise à jour par-dessus la v3.0.0 : même certificat de signature, tes
  données sont conservées (ne désinstalle pas, n'efface pas les données).

| Défi doux : séance | Compteur caméra de pompes |
|---|---|
| ![Séance du défi doux 14 jours, données fictives](screenshots/defi-doux-seance-390dp.png) | ![Compteur caméra de pompes, données fictives](screenshots/compteur-camera-390dp.png) |

*Captures : reproductions fidèles de l'interface avec des données
fictives (route 90 → 70 kg), pas des captures d'appareil.*

## Fonctionnalités

- **Interface Essentiel** : Accueil simplifié (score du jour, conseil,
  route par paliers, pas avec leur source, eau en un toucher, ressenti),
  Activité rangée en 5 sections, 4 palettes de thèmes. Les interfaces
  classiques restent disponibles.
- **Poids** : pesées, graphique, IMC (seulement si la taille est
  renseignée), paliers et badges dynamiques, prévision estimée.
- **Eau et pas** : objectif eau intelligent (poids + chaleur, ville
  météo choisie par toi, optionnelle), pas Google Fit après autorisation,
  objectif progressif, widget écran d'accueil.
- **Manger** : journal des repas, calories/macros calculés depuis ton
  profil (âge à renseigner), aliments marocains, courses 5-4-3-2-1,
  protéines.
- **Jeûner** : jeûne intermittent progressif, défi 32 jours avant le
  Ramadan, horaires et rappels.
- **Suivi** : sommeil, tension artérielle, glycémie, mensurations,
  médicaments, rapport médecin, exports Excel/PDF/partage.
- **Appareils** : balance et montre connectées via les données santé du
  téléphone, après tes autorisations.
- **Coach IA (optionnel)** : ta propre clé API, saisie uniquement dans
  l'application, jamais incluse dans les sauvegardes. Sans clé, tout le
  reste fonctionne.
- **Sauvegardes** : export/import JSON, sauvegardes locales, sauvegarde
  manuelle vers Drive via le sélecteur Android. Les anciennes sauvegardes
  restent importables.
- **Défi doux 14 jours** : séances progressives avec GIF hors ligne et
  compteur caméra de pompes optionnel (analyse locale, aucune image
  enregistrée ni envoyée, compteur manuel en secours).
- **Verrouillage type banque** : code/mot de passe d'abord, empreinte
  uniquement au toucher. Les captures d'écran restent toujours autorisées.

## Installation

APK prêt à installer : [`apk/Sante-v3.2.0.apk`](apk/Sante-v3.2.0.apk)
(Android 8.0 minimum). Guide pas à pas :
[GUIDE-INSTALLATION.md](GUIDE-INSTALLATION.md).

SHA-256 de l'APK :

```
827c1b401afe5dbbd1748bc683a98d5a7323288310e731c2cc1f9037d3b88907
```

Santé n'est pas sur le Play Store : l'installation se fait manuellement
depuis ce dépôt. Une mise à jour s'installe par-dessus l'ancienne
version, sans désinstaller, en conservant les données.

## Confidentialité

- Sans compte, données stockées localement sur le téléphone.
- Aucune donnée personnelle dans l'installation neuve ni dans ce dépôt.
- Réseau seulement pour les fonctions que tu actives : météo de ta ville,
  Coach IA avec ta clé, Drive si tu le choisis.
- La clé API du Coach IA reste dans l'application, chiffrée localement,
  et est exclue des sauvegardes exportées.
- La caméra ne sert qu'au compteur de pompes, si tu le lances :
  l'analyse se fait sur l'appareil, aucune image n'est enregistrée,
  stockée ou envoyée.

## Limites honnêtes

- Calories, macros, IMC, prévisions et conseils sont des **estimations**,
  pas un avis médical. En cas de doute, de traitement ou de pathologie,
  demande à ton médecin.
- Le Coach IA exige ta propre clé API (fournisseur de ton choix) ; les
  réponses dépendent de ce fournisseur.
- Les pas Google Fit et les données balance/montre exigent tes
  autorisations Android ; sans elles, saisie manuelle.
- La synchronisation automatique Drive est codée mais exige un client
  OAuth Android déclaré pour le package et le certificat de signature :
  non garantie avec cet APK. La sauvegarde manuelle Drive fonctionne.
- Application personnelle partagée telle quelle, sans garantie.

## Code source

- `app/src/main/` : sources Kotlin (Views) et ressources FR/AR.
- `tests/` : tests unitaires JUnit (logique, Essentiel, profil/migration).
- `manual-build.py` : build sans Gradle (aapt2 + Kotlin + d8), configuré
  uniquement par variables d'environnement, sans chemin personnel ni
  secret ; APK non signé par défaut, signature avec ta propre clé si tu
  fournis les variables `SANTE_KEYSTORE*`. Il exige le cache de
  dépendances AndroidX/coroutines résolu par Gradle (`DEPS_DIR`) :
  le chemin simple reste Android Studio / Gradle avec les fichiers
  `build.gradle.kts` fournis.
- Le package Android reste `com.amine.sante` et certains noms internes
  historiques (fichiers de préférences, canal de notifications) sont
  conservés volontairement : les changer perdrait les données des
  utilisateurs déjà installés. Le nom visible est **Santé / صحة** partout.

Licence : [MIT](LICENSE), © 2026 Tech Lab.

---

## English summary

**Santé / صحة** is an offline-first, account-free Android health tracker
(French/Arabic RTL): weight route with dynamic milestones from your own
start/target/height, water, steps (Google Fit, with permission), meals,
gentle calories/macros, intermittent fasting and Ramadan, sleep, blood
pressure, glucose, sport, reminders, exports and backups. Fresh installs
start empty. Optional AI coach with your own API key (never backed up).
Estimates only, not medical advice. Sideload APK in `apk/`, MIT licence.

## ملخص بالعربية

**صحة / Santé** تطبيق أندرويد لتتبع الصحة يعمل أولا دون اتصال ودون
حساب، بالفرنسية والعربية: الوزن والطريق نحو هدفك بمراحل ديناميكية من
وزن البداية والهدف والطول التي تدخلها بنفسك، الماء، الخطوات، الوجبات،
السعرات والماكروز بلطف، الصيام المتقطع ورمضان، النوم، ضغط الدم، سكر
الدم، الرياضة، التذكيرات والتصدير والنسخ الاحتياطي. التثبيت الجديد
يبدأ فارغا. المدرب الذكي اختياري بمفتاحك الخاص. التقديرات ليست نصيحة
طبية. الترخيص MIT.
