# Jarvis

Assistant personnel pour Android 13 et plus (pensé pour Android 16) : il se commande à la voix (« Jarvis, ouvre YouTube ») ou par gestes devant la caméra.

## Ce qui se passe sur le téléphone

- **Écoute** : détecteur de voix Silero puis transcription française [Kroko](https://huggingface.co/Banafo/Kroko-ASR) avec sherpa-onnx, hors ligne.
- **Écoute précise** (facultative, gratuite) : les phrases adressées à Jarvis sont relues par [Parakeet v3](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3) de NVIDIA (CC BY 4.0), hors ligne. À télécharger une fois depuis l'application : 490 Mo (`FineEar.kt`).
- **Commandes courantes** : comprises sans IA ni Internet, même plusieurs à la suite (« ouvre Discord, scrolle et ouvre mes mails ») (`core/`).
- **Noms d'applications** : si un nom n'est pas reconnu, Jarvis propose le plus proche et retient la réponse. On peut aussi lui apprendre un mot : « quand je dis la zique, ouvre Spotify ».
- **Gestes** : MediaPipe, hors ligne. Par défaut, la caméra avant guette ✌️ tant que l'écran est allumé ; ce geste active tous les autres. Réglable dans l'application.
- **Contrôle** : service d'accessibilité d'Android. Android décoche cet accès quand une appli est fermée de force : Jarvis n'apparaît donc pas dans les applis récentes et demande à être exclu de l'économie de batterie (`KeepAlive.kt`).

## Avec une clé d'IA (facultatif)

Ce que Jarvis ne comprend pas seul, les questions et la description de photos passent par une IA :

- **Google Gemini** (`Gemini.kt`), gratuit et sans carte bancaire, avec un quota par jour. Quand un modèle a épuisé le sien, Jarvis passe au suivant, puis continue sans IA jusqu'au lendemain.
- **Claude** (`Brain.kt`), payant, si la clé commence par `sk-ant-`.

La demande, les éléments de l'écran concerné et les photos demandées sont alors envoyés au service choisi, ainsi que l'enregistrement de la demande pour Google. Hors d'Europe, Google peut se servir des échanges gratuits pour améliorer ses produits.
Les appels sont faits en HTTP direct, sans SDK.

## Garde-fous

- Envoyer, payer, supprimer, publier ou appeler sur décision de l'IA demande un « oui » ou un pouce levé.
- L'IA ne peut ni lire ni toucher les applications reconnues comme bancaires, de paiement ou de mots de passe, ni les champs de mot de passe.
- Téléphone verrouillé : seules les actions sans donnée privée fonctionnent (heure, lampe, volume, réveil…).
- Un appui sur la bulle arrête tout. La notification permet d'éteindre Jarvis.

## Fabriquer l'application

```
./gradlew :core:test :app:testDebugUnitTest :app:assembleRelease
```

Il faut le SDK Android et Java 21. Les modèles sont téléchargés et vérifiés automatiquement au premier lancement.
L'APK est signé avec la clé de débogage de la machine : pour passer à une version fabriquée ailleurs, il faut d'abord désinstaller l'ancienne.

## Organisation

| Fichier | Rôle |
|---|---|
| `core/` | Nom d'activation, commandes, contacts, règles de sécurité |
| `Ears.kt`, `Voice.kt`, `Eyes.kt` | Écoute, parole, caméra |
| `PhoneControlService.kt`, `PhoneActions.kt` | Actions sur le téléphone |
| `FineEar.kt` | Écoute précise et son téléchargement |
| `Gemini.kt`, `Brain.kt`, `AgentHands.kt` | IA et garde-fous |
| `JarvisService.kt`, `MainActivity.kt` | Service permanent et écran |
