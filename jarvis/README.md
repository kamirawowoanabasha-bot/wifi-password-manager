# Jarvis

Assistant personnel pour Android 13 et plus (pensé pour Android 16) : il se commande à la voix (« Jarvis, ouvre YouTube ») ou par gestes devant la caméra.

## Ce qui se passe sur le téléphone

- **Écoute** : détecteur de voix Silero puis transcription française [Kroko](https://huggingface.co/Banafo/Kroko-ASR) avec sherpa-onnx, hors ligne.
- **Commandes courantes** : comprises sans IA ni Internet (`core/`).
- **Gestes** : MediaPipe, hors ligne. Par défaut, la caméra avant guette ✌️ tant que l'écran est allumé ; ce geste active tous les autres. Réglable dans l'application.
- **Contrôle** : service d'accessibilité d'Android. Android décoche cet accès quand une appli est fermée de force : Jarvis n'apparaît donc pas dans les applis récentes et demande à être exclu de l'économie de batterie (`KeepAlive.kt`).

## Avec une clé Claude (facultatif)

Les demandes complexes, les questions et la description de photos passent par l'API d'Anthropic (`Brain.kt`). Les demandes, les éléments de l'écran concerné et les photos demandées lui sont alors envoyés.
Si la clé est refusée ou sans crédit, Jarvis continue en mode gratuit.
L'appel est fait en HTTP direct : le SDK Java officiel est prévu pour les serveurs et pèse 58 Mo.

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
| `Brain.kt`, `AgentHands.kt` | IA et garde-fous |
| `JarvisService.kt`, `MainActivity.kt` | Service permanent et écran |
