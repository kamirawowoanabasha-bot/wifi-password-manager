# Jarvis

Assistant personnel pour Android 13 et plus (pensé pour Android 16) : il se commande à la voix (« Jarvis, ouvre YouTube ») ou par gestes devant la caméra.

## Ce qui se passe sur le téléphone

- **Écoute** : détecteur de voix Silero puis transcription française [Kroko](https://huggingface.co/Banafo/Kroko-ASR) avec sherpa-onnx, hors ligne.
- **Réécoute** : le moteur avance par tranches de 1,3 s, et un mot à cheval sur deux tranches est mal lu. Une phrase adressée à Jarvis mais pas claire est donc relue avec un autre découpage, et la version la plus claire est gardée (`Hearing.kt`).
- **Son nom et tes mots** : la petite oreille écrit « Jarvis » de cent façons (« Gervice », « Jardie », « J'invite »…). Les plus éloignées ne comptent que suivies d'un ordre clair (`WakeWord.kt`), et les fautes fréquentes des ordres sont rattrapées (`Slips.kt`). Jarvis apprend aussi la voix de son utilisateur : cinq phrases à lire dans les réglages, ou tout seul quand il a fallu répéter (`NameLearner.kt`).
- **Écoute précise** (facultative, gratuite) : les phrases adressées à Jarvis sont relues par [Parakeet v3](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3) de NVIDIA (CC BY 4.0), hors ligne. À télécharger une fois depuis l'application : 490 Mo (`FineEar.kt`).
- **Volume du micro** : une voix faible ou lointaine est amplifiée (`Sound.kt` dans `core/`). La fin d'une phrase est repérée plus vite quand l'ordre est complet, plus tard si elle s'arrête sur « et » ou « dans ».
- **Interruption** : pendant qu'il parle, Jarvis passe sur le micro des appels, qui retire l'écho du haut-parleur, et ne guette plus que « Jarvis » et « stop » (`Echo`, `Ears.kt`).
- **Voix naturelle** (facultative, gratuite) : [Supertonic 3](https://github.com/supertone-inc/supertonic), dix voix françaises, hors ligne. À télécharger une fois : 130 Mo (`NaturalVoice.kt`). Sans elle, ou si le téléphone est trop lent, Jarvis se sert de la synthèse vocale d'Android.
- **Commandes courantes** : comprises sans IA ni Internet, même plusieurs à la suite (« ouvre Discord, scrolle et ouvre mes mails ») (`core/`).
- **Mémoire, routines, rappels** : « retiens que… », « quand je dis bonne nuit, coupe le son et éteins la lampe », « rappelle-moi dans dix minutes de… » (`Notes.kt`, `Reminders.kt`). Jarvis refuse de noter les codes et les mots de passe.
- **Noms d'applications** : si un nom n'est pas reconnu, Jarvis propose le plus proche et retient la réponse. On peut aussi lui apprendre un mot : « quand je dis la zique, ouvre Spotify ».
- **Gestes** : hors ligne. Par défaut, la caméra avant guette ✌️ tant que l'écran est allumé ; ce geste active tous les autres. Réglable dans l'application. Voir « Lecture des gestes ».
- **Contrôle** : service d'accessibilité d'Android. Android décoche cet accès quand une appli est fermée de force : Jarvis n'apparaît donc pas dans les applis récentes et demande à être exclu de l'économie de batterie (`KeepAlive.kt`).

### Mesures de l'écoute

| 400 ordres jamais entendus, 16 voix | Version 2.0 | Version 2.1 |
|---|---|---|
| Son nom est entendu | 72 % | 91 % |
| L'ordre est compris | 62 % | 84 % |
| Réveils pour rien, sur 384 autres phrases | 0 | 0 |

Ce sont des voix de synthèse avec un bruit de fond, sans clé d'IA ni « Écoute précise ». Quelques fautes vues dans ces essais ont ensuite été ajoutées aux corrections. Un prénom très proche comme « Harvey » le réveille. Rien de cela n'a été mesuré sur un vrai téléphone.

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

- **Conversation en direct** avec Gemini Live (`Live.kt`, `LiveTalk.kt`) : on parle, il répond de vive voix, on enchaîne sans redire son nom, et il agit pendant ce temps. Elle s'ouvre en touchant l'orbe ou en posant une question, et se ferme après un silence. Si Google la refuse, la demande passe à l'IA ordinaire.
- **Google Gemini** (`Gemini.kt`), gratuit et sans carte bancaire, avec un quota par jour. Quand un modèle a épuisé le sien, Jarvis passe au suivant, puis continue sans IA jusqu'au lendemain.
- **Claude** (`Brain.kt`), payant, si la clé commence par `sk-ant-`.

La demande, les derniers échanges, ce que Jarvis a retenu, les éléments de l'écran concerné et les photos demandées sont alors envoyés au service choisi, ainsi que l'enregistrement de la demande pour Google. Pendant une conversation en direct, tout ce que capte le micro part chez Google ; le reste du temps, rien. Hors d'Europe, Google peut se servir des échanges gratuits pour améliorer ses produits.
Les appels sont faits en HTTP direct, sans SDK.

## Garde-fous

- Envoyer, payer, supprimer, publier ou appeler sur décision de l'IA demande un « oui » ou un pouce levé.
- L'IA ne peut ni lire ni toucher les applications reconnues comme bancaires, de paiement ou de mots de passe, ni les champs de mot de passe.
- Téléphone verrouillé : seules les actions sans donnée privée fonctionnent (heure, lampe, volume, réveil…).
- Un appui sur la bulle arrête tout. La notification permet d'éteindre Jarvis.
- MediaPipe envoie d'habitude à Google des statistiques d'utilisation (jamais d'images). Jarvis coupe cet envoi : elles sont effacées sur le téléphone (`AndroidManifest.xml`).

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
| `Ears.kt`, `Voice.kt`, `Sound.kt` | Écoute, parole, micro et haut-parleur |
| `NaturalVoice.kt`, `Packs.kt` | Voix naturelle, moteurs à télécharger |
| `Live.kt`, `LiveTalk.kt`, `Persona.kt` | Conversation en direct, caractère |
| `Eyes.kt`, `Posture.kt` | Caméra, orientation du téléphone |
| `PhoneControlService.kt`, `PhoneActions.kt` | Actions sur le téléphone |
| `FineEar.kt` | Écoute précise |
| `Notes.kt`, `Reminders.kt`, `Chat.kt` | Mémoire et routines, rappels, discussion |
| `Gemini.kt`, `Brain.kt`, `AgentHands.kt` | IA et garde-fous |
| `JarvisService.kt` | Service permanent |
| `MainActivity.kt`, `HomePage.kt`, `ChatPage.kt`, `SettingsPages.kt`, `SetupPage.kt`, `HelpPage.kt` | Pages de l'application |
| `Reactor.kt`, `Overlay.kt`, `Theme.kt`, `Parts.kt` | Orbe, bulle et lueur, apparence |

## Inspirations

Les versions 2 viennent de la lecture d'autres assistants ouverts : [KMJ-JARVIS](https://github.com/KMJ-TIPS/KMJ-JARVIS) (orbe qui suit la voix), [ADA V2](https://github.com/nazirlouis/ada_v2) et [Mark-L](https://github.com/FatihMakes/Mark-L) (conversation en direct), [OpenPhoneUse](https://github.com/joungminsung/OpenPhoneUse) et [Panda](https://github.com/Ayush0Chaudhary/blurr) (gestes groupés dans les applications), [Priler/jarvis](https://github.com/Priler/jarvis) et [Dicio](https://github.com/Stypox/dicio-android) (écoute sans Internet), [isair/jarvis](https://github.com/isair/jarvis) (mémoire, enchaînement sans redire le nom). Seules les idées ont été reprises : aucun code n'a été copié.
