# Installer Santé / صحة (Android)

Santé n'est pas sur le Play Store. L'APK se télécharge depuis ce dépôt
(dossier `apk/`) et s'installe manuellement (« sideload »).

## Étapes

1. Télécharge `apk/Sante-v3.0.0.apk` sur ton téléphone Android
   (Android 8.0 / API 26 minimum).
2. Ouvre le fichier téléchargé. Android demandera peut-être
   d'autoriser l'installation depuis ton navigateur ou ton gestionnaire
   de fichiers : accepte pour cette source, puis reviens à l'installation.
3. Touche **Installer**. Si Android affiche un avertissement de sécurité
   pour une application hors Play Store, vérifie que le fichier vient bien
   de ce dépôt, puis confirme.
4. Ouvre **Santé**. Au premier lancement, indique ton poids de départ,
   ton poids objectif et ta taille. L'application démarre vide :
   aucune donnée n'est pré-remplie.
5. Autorise les notifications si tu veux les rappels. Les pas Google Fit,
   la balance et la montre connectées demandent leurs autorisations
   séparées, seulement si tu actives ces fonctions.

## Mettre à jour

Installe le nouvel APK par-dessus l'ancien, sans désinstaller :
tes données et réglages sont conservés. Ne désinstalle pas avant une
mise à jour, sinon les données locales sont perdues (pense aux
sauvegardes intégrées : export JSON, sauvegarde locale, Drive).

## Vérifier le fichier

SHA-256 de `Sante-v3.0.0.apk` :

```
1cee461d2584591b315a12cabfa10d1c760bb74502dccdfe41a45201f7a4c6cc
```

## Limites honnêtes

- Le Coach IA nécessite **ta propre clé API**, saisie uniquement dans
  l'application ; elle n'est jamais incluse dans les sauvegardes.
- Les pas viennent de Google Fit après ton autorisation ; sans elle,
  la saisie manuelle reste possible.
- La sauvegarde manuelle vers Drive (sélecteur de fichiers Android)
  fonctionne sans compte dans l'app. La synchronisation automatique
  Drive (`drive.appdata`) est codée mais exige un client OAuth Android
  déclaré pour le package et le certificat de signature : elle n'est
  pas garantie fonctionnelle avec cet APK.
- Calories, macros, prévisions et IMC sont des **estimations**, pas un
  avis médical. En cas de doute, de traitement ou de pathologie,
  demande à ton médecin.
