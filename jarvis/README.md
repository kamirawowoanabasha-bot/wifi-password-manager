# Jarvis

Assistant personnel pour Android 13 et plus (pensé pour Android 16) : il se commande à la voix (« Jarvis, ouvre YouTube ») ou par gestes devant la caméra.

## Ce qui se passe sur le téléphone

- **Écoute** : détecteur de voix Silero puis transcription française [Kroko](https://huggingface.co/Banafo/Kroko-ASR) avec sherpa-onnx, hors ligne.
- **Écoute précise** (facultative, gratuite) : les phrases adressées à Jarvis sont relues par [Parakeet v3](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3) de NVIDIA (CC BY 4.0), hors ligne. À télécharger une fois depuis l'application : 490 Mo (`FineEar.kt`).
- **Commandes courantes** : comprises sans IA ni Internet, même plusieurs à la suite (« ouvre Discord, scrolle et ouvre mes mails ») (`core/`).
- **Noms d'applications** : si un nom n'est pas reconnu, Jarvis propose le plus proche et retient la réponse. On peut aussi lui apprendre un mot : « quand je dis la zique, ouvre Spotify ».
- **Gestes** : hors ligne. Par défaut, la caméra avant guette ✌️ tant que l'écran est allumé ; ce geste active tous les autres. Réglable dans l'application. Voir « Lecture des gestes ».
- **Contrôle** : service d'accessibilité d'Android. Android décoche cet accès quand une appli est fermée de force : Jarvis n'apparaît donc pas dans les applis récentes et demande à être exclu de l'économie de batterie (`KeepAlive.kt`).

## Lecture des gestes

[MediaPipe](https://ai.google.dev/edge/mediapipe/solutions/vision/gesture_recognizer) trouve les 21 points de chaque main. Son lecteur de gestes d'origine est trop strict : main un peu penchée, poing ou téléphone tourné, il ne reconnaît presque rien. Jarvis a donc le sien :

- `Hands.kt` : 45 mesures (doigts tendus ou pliés, orientation, paume ou dos), puis la moyenne de quatre petits réseaux de neurones (`gestes.bin`, 29 Ko).
- `Gestures.kt` : choix de la bonne main, puis déclenchement quand le geste est tenu, main immobile et entière dans l'image.
- `Eyes.kt` et `Posture.kt` : image toujours droite même quand le téléphone est tourné, grain de la pénombre atténué, zoom au centre tant qu'aucune main n'est vue.

| Essais sur ordinateur | Lecteur d'origine | Jarvis |
|---|---|---|
| Gestes qui partent, de 50 cm à 2 m (144 petits films) | 42 % | 88 % |
| Gestes qui partent dans la pénombre (81 petits films) | 40 % | 79 % |
| Déclenchements par erreur (35 min de vidéos de gens qui se servent de leurs mains) | 18 | 4 |

Les films sont simulés à partir de photos que les réseaux testés n'avaient pas vues. Les erreurs ont été comptées à l'œil, sans les cas discutables (4 et 3), et les derniers réglages choisis sur ces mêmes vidéos : le chiffre est donc un peu optimiste. ☝️, 👎 et 🤟 avaient peu d'exemples. Rien de cela n'a été mesuré sur un vrai téléphone.

Les réseaux ont été appris sur les points de mains tirés de photos [Open Images](https://storage.googleapis.com/openimages/web/index.html) (CC BY 2.0), de l'exemple pierre-papier-ciseaux de MediaPipe et de vidéos Kinetics-600, étiquetés à la main. Aucune photo ni vidéo n'est dans ce dépôt ; `mains.txt`, qui sert aux tests, ne contient que des coordonnées de points.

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
| `core/` | Nom d'activation, commandes, gestes, contacts, règles de sécurité |
| `Ears.kt`, `Voice.kt` | Écoute, parole |
| `Eyes.kt`, `Posture.kt` | Caméra, orientation du téléphone |
| `PhoneControlService.kt`, `PhoneActions.kt` | Actions sur le téléphone |
| `FineEar.kt` | Écoute précise et son téléchargement |
| `Gemini.kt`, `Brain.kt`, `AgentHands.kt` | IA et garde-fous |
| `JarvisService.kt`, `MainActivity.kt` | Service permanent et écran |
