# Jarvis

Assistant personnel pour Android 13 et plus (pensé pour Android 16) : il se commande à la voix (« Jarvis, ouvre YouTube ») ou par gestes devant la caméra.

## Ce qui se passe sur le téléphone

- **Écoute** : détecteur de voix Silero puis transcription française [Kroko](https://huggingface.co/Banafo/Kroko-ASR) avec sherpa-onnx, hors ligne.
- **Réécoute** : le moteur avance par tranches de 1,3 s, et un mot à cheval sur deux tranches est mal lu. Une phrase adressée à Jarvis mais pas claire est donc relue avec un autre découpage, et la version la plus claire est gardée (`Hearing.kt`).
- **Son nom et tes mots** : la petite oreille écrit « Jarvis » de cent façons (« Gervice », « Jardie », « J'invite »…). Les plus éloignées ne comptent que suivies d'un ordre clair (`WakeWord.kt`), et les fautes fréquentes des ordres sont rattrapées (`Slips.kt`). Jarvis apprend aussi la voix de son utilisateur : cinq phrases à lire dans les réglages, ou tout seul quand il a fallu répéter (`NameLearner.kt`).
- **Écoute précise** (facultative, gratuite) : les phrases adressées à Jarvis sont relues par [Parakeet v3](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3) de NVIDIA (CC BY 4.0), hors ligne. À télécharger une fois depuis l'application : 490 Mo (`FineEar.kt`).
- **Volume du micro** : une voix faible ou lointaine est amplifiée (`Sound.kt` dans `core/`).
- **Fin de phrase** (`Phrases.kt`, `Dialogue.kt`) : dès que la voix s'arrête, la fin de la phrase est lue sans attendre. Le nom d'une routine part après 0,4 s de silence, un ordre complet après 0,55 s, le reste après 0,85 s, et une phrase qui s'arrête sur « et » ou « dans » attend 1,5 s. Si la voix reprend, la phrase est réécoutée depuis son début : elle n'est pas coupée. Un téléphone trop lent pour ça ne lit rien en avance.
- **Interruption** : pendant qu'il parle, Jarvis passe sur le micro des appels, qui retire l'écho du haut-parleur, et ne guette plus que « Jarvis » et « stop » (`Echo`, `Ears.kt`).
- **Voix naturelle** (facultative, gratuite) : [Supertonic 3](https://github.com/supertone-inc/supertonic), dix voix françaises, hors ligne. À télécharger une fois : 130 Mo (`NaturalVoice.kt`). Sans elle, ou si le téléphone est trop lent, Jarvis se sert de la synthèse vocale d'Android.
- **Commandes courantes** : comprises sans IA ni Internet, même plusieurs à la suite (« ouvre Discord, scrolle et ouvre mes mails ») (`core/`).
- **Mémoire, routines, rappels** : « retiens que… », « quand je dis bonne nuit, coupe le son et éteins la lampe », « rappelle-moi dans dix minutes de… » (`Notes.kt`, `Reminders.kt`). Jarvis refuse de noter les codes et les mots de passe. Dans une routine, l'IA ne fait que l'étape qu'il n'a pas comprise.
- **À une heure donnée** (`Schedule.kt` dans `core/`, `Errands.kt`, `Reminders.kt`) : « à 6 h 30, va sur le Play Store et télécharge Solo Leveling Arise », « dans 20 minutes, coupe le son ». L'heure se dit où l'on veut dans la phrase, et ne compte pas quand elle fait partie d'autre chose (un message, une recherche, un rappel). Jarvis vérifie tout de suite que ce sera possible, le note, et demande « Tu veux dire ce soir ? » si l'heure est ambiguë. Après « à 6 h 30… », il attend la suite plus longtemps que d'habitude, puis demande ce qu'il devra faire. Le moment venu, une alarme d'Android le réveille, il rallume l'écran, fait ce qui était prévu et laisse le résultat dans une notification, sans parler pour un téléchargement. Personne n'est là pour recommencer : si Internet manque à ce moment-là, il l'attend un quart d'heure, et si le Play Store ne répond pas, il réessaie plusieurs fois. Deux ordres prévus à la même heure se font l'un après l'autre. Il ne contourne jamais le code du téléphone : soit il propose de rester éveillé jusque-là sur une page noire (`WakeActivity`), soit il sonne et agit dès que le téléphone est déverrouillé. « Qu'est-ce que tu dois faire ? » et « annule ce que tu dois faire » marchent aussi. « Tous les jours à 7 h » n'est pas encore possible.
- **Télécharger une application** (`Market.kt` dans `core/`, `Store.kt`) : « télécharge Discord ». Les noms anglais arrivent très déformés (« Solo lève l'inégarise ») : Jarvis compare leurs sons à une cinquantaine d'applications connues, demande s'il hésite, et cherche les autres par leur nom sur le Play Store. Sur la page, il n'appuie que sur le bouton « Installer » placé sous le nom de l'application, jamais sur celui d'une réclame, puis vérifie que le téléchargement a commencé. Il touche « Ignorer » quand le Play Store propose un moyen de paiement, préfère attendre le Wi-Fi, et s'arrête en le disant devant un prix, un mot de passe, l'accord d'un parent ou un téléphone plein.
- **Nom des routines** (`Phrasebook.kt`) : « en bien bien » n'est pas une phrase courante, et la petite oreille écrit plutôt « sent bien ». Jarvis compare donc ce qui s'entend, pas ce qui s'écrit. Dans le doute, il demande une fois « Tu veux que je lance… ? » et retient comment l'oreille écrit ce nom. « C'est pas ça » le lui fait oublier. Deux noms qui s'entendent pareil sont la même routine.
- **Noms d'applications** : si un nom n'est pas reconnu, Jarvis propose le plus proche et retient la réponse. On peut aussi lui apprendre un mot : « quand je dis la zique, ouvre Spotify ».
- **Gestes** : hors ligne. Par défaut, la caméra avant guette ✌️ tant que l'écran est allumé ; ce geste active tous les autres. Réglable dans l'application. Voir « Lecture des gestes ».
- **Contrôle** : service d'accessibilité d'Android. Android décoche cet accès quand une appli est fermée de force : Jarvis n'apparaît donc pas dans les applis récentes et demande à être exclu de l'économie de batterie (`KeepAlive.kt`).
- **Agir dans une appli** (`Finder.kt`) : Jarvis appuie dès qu'il voit le bouton, sans attendre pour rien. S'il ne le voit pas encore, il laisse la page charger (deux lectures identiques de suite), puis fait défiler pour le chercher. Il compte aussi : « le troisième son », « le dernier message », « le deuxième son de Jul ». « Va dans la bibliothèque » vaut « clique sur bibliothèque ». Quand il refait un chemin déjà réussi et se perd (l'appli s'est rouverte plus loin), il la rouvre à sa première page et refait les mêmes appuis, une seule fois. Un bouton qui ne change pas la page (un interrupteur, un cœur) n'est suivi d'aucune attente, et Jarvis retient où il a trouvé chaque bouton pour y retourner tout droit (`Paths.kt`).
- **Barre de recherche du téléphone** (`SearchBars.kt`) : « va sur la barre de recherche, écris Spotify, ouvre-le ». Il la cherche en bas de l'écran d'accueil, sur la page d'à côté, puis avec toutes les applications, et retient où elle était. « Écris… » depuis l'écran d'accueil va dans cette barre ; dans une application, Jarvis attend la zone de texte, ou touche d'abord ce qui l'ouvre (« Ajouter un commentaire »).
- **Le son en cours et ses paroles** (`Player.kt`) : dans les applis de musique, la liste passe derrière la barre du bas, et Android dit « visible » une ligne qu'un doigt ne peut pas toucher. « Rentre dans le son » appuie donc sur la barre elle-même, vérifie que le son s'est ouvert en grand, sinon essaie du doigt sur son titre, puis en la tirant vers le haut. Partout ailleurs aussi, une ligne cachée derrière une barre n'est plus prise pour ce qu'elle recouvre. « Mets les paroles » fait défiler la page du son jusqu'à la carte ou au bouton « Paroles ». « Appuie sur la parole « … » » fait défiler les paroles jusqu'à la phrase, même redite de mémoire ou à cheval sur deux lignes (`Verses.kt` dans `core/`), et appuie dessus. Si l'application dessine ses paroles sans les dire à Android, Jarvis les lit sur l'image de l'écran avec [ML Kit](https://developers.google.com/ml-kit/vision/text-recognition/v2) (`Reader.kt`) : sur le téléphone, sans rien envoyer.
- **Ce qu'il retient** (`Learned` dans `Notes.kt`) : quand l'IA réussit une demande dans une appli, ou quand l'utilisateur la lui montre, les gestes sont gardés. La fois d'après, ils sont refaits sans IA, donc sans crédit, même pour un autre nom (« la discussion de Rayan » au lieu de Karim). Les réponses de l'IA qui ne changent pas sont gardées aussi.
- **Regarde-moi faire** (`Watcher.kt`, `Overlay.kt`) : l'utilisateur montre les gestes une fois, Jarvis les note comme des ordres simples (« clique sur « Bibliothèque » », « le 3e « Suivre » », « appuie longtemps sur « Nora » », « écris « Djadja » », « appuie sur entrée », « volume à 80 », « vidéo suivante »…), puis les refait seul. Beaucoup d'applis (Compose, Flutter, React Native) n'envoient pas les appuis à l'accessibilité : une vitre transparente posée devant l'appli, entre les barres du haut et du bas et au-dessus du clavier, voit le doigt, puis Jarvis refait l'appui par le nom du bouton ou, à défaut, avec un vrai geste. Les détours sont retirés (une autre appli, un retour en arrière, une page qu'on a quittée), une question qui ne revient pas à chaque fois (« Tout accepter ») devient « si besoin, … », un bouton sans nom est retenu par sa place. La leçon se termine par la bulle « Terminer » ou « c'est bon », se refait avec « recommence », s'oublie avec « annule », et s'arrête seule après une minute de calme. Elle s'arrête net devant un mot de passe, un numéro de carte ou une appli de banque, et n'en garde rien.

### Mesures de l'écoute

| 400 ordres jamais entendus, 16 voix | Version 2.0 | Version 2.1 | Version 2.2 |
|---|---|---|---|
| Son nom est entendu | 72 % | 91 % | 92 % |
| L'ordre est compris | 62 % | 84 % | 88 % |
| Réveils pour rien, sur 384 autres phrases | 0 | 0 | 0 |

Ce sont des voix de synthèse avec un bruit de fond, sans clé d'IA ni « Écoute précise ». Quelques fautes vues dans ces essais ont ensuite été ajoutées aux corrections : la colonne 2.2 rejoue les mêmes enregistrements, elle ne mesure donc que la lecture des mots, pas l'oreille. Un prénom très proche comme « Harvey » le réveille. Rien de cela n'a été mesuré sur un vrai téléphone.

Les phrases propres à la 2.2 (« clique sur le troisième son », « va dans la bibliothèque », « regarde-moi faire », « recommence »… : 20 phrases, 16 voix, 320 essais) donnent le même genre de résultat : nom entendu 90 %, ordre compris 82 %, détails exacts 68 %. Les ratés viennent surtout du nom (« Charlie », « J'arrive ») et de mots rares (« Akimbo », « vingtième » écrit « XXe »).

Celles de la 2.4 (« rentre dans le son », « mets les paroles », « appuie sur la parole… », « clique sur la barre en bas », « ouvre le son en grand »… : 7 phrases courtes, 16 voix) sont comprises de 11 à 16 fois sur 16 sur des enregistrements qui n'avaient pas servi à écrire les corrections, puis au moins 15 fois sur 16 une fois leurs fautes ajoutées. La longue phrase qui dicte toute une routine passe moins bien, 1 fois sur 2 : ces voix lisent « Akimbo », « Bottega » et « Spotify » de travers. Une fois la routine enregistrée, « bébé, fais-moi plaisir » la lance 26 fois sur 32, et Jarvis demande confirmation 4 autres fois.

Celles de la 2.5 (« à six heures trente, va sur Play Store, télécharge Solo Leveling Arise », « dans dix minutes, ouvre Spotify », « installe Discord »… : 14 phrases, 16 voix, 224 essais, avec du bruit) sont comprises 84 fois sur 100, heure comprise. Le nom de l'application est reconnu d'office 2 fois sur 3, et après une question 1 fois sur 6 ; les autres sont cherchés tels quels sur le Play Store. Ces enregistrements ont servi à régler la comparaison des noms : le chiffre est donc un peu optimiste. Écrire la demande dans la discussion évite le problème.

### Mesures des routines

| Téléphone simulé : une appli s'ouvre en 2 s, une page en 0,6 s | Version 2.2 | Version 2.3 |
|---|---|---|
| Spotify, bibliothèque, album, son | 4,7 s | 4,5 s |
| La même, avec un son loin dans la liste | 8,0 s | 6,6 s, puis 5,9 s les fois suivantes |
| TikTok, trois vidéos plus loin, Snapchat (gestes montrés) | 16,4 s | 7,3 s |
| Quatre interrupteurs de la même page | 6,4 s | 3,8 s |
| Chercher dans Vinted et ouvrir le premier résultat | 6,1 s | 5,3 s |
| Discord : ouvrir un salon, écrire, envoyer | échec | 4,5 s |
| Barre de recherche de l'accueil, Spotify, un album | échec | 2,6 s |

Le temps que l'application met à s'ouvrir et à charger est compris : 3,4 s sur 4,5 pour Spotify. Le départ, lui, est mesuré avec 160 phrases de routines dites par 16 voix de synthèse, sur un ordinateur : 1,2 s après la fin de la voix en 2.2, 0,6 s en 2.3. Sans IA ni « Écoute précise », « en bien bien » est reconnu 13 fois sur 16, au lieu d'une. Rien de cela n'a été mesuré sur un vrai téléphone.

## Lecture des gestes

Un réseau ne voit bien une main que si elle est assez grande dans l'image qu'on lui montre. Jusqu'à la 2.5, Jarvis réduisait toute l'image : une main au fond ou sur le côté n'y faisait plus que quelques points. Il cherche maintenant la main là où elle peut être, dans l'image en pleine taille, puis la suit. Les deux réseaux de [MediaPipe](https://ai.google.dev/edge/mediapipe/solutions/vision/hand_landmarker) (`hand_landmarker.task`, Apache 2.0) sont lancés directement avec LiteRT : l'un trouve une paume, l'autre place les 21 points d'une main.

- `Picture.kt` : l'image telle qu'elle sort de la caméra (1280 × 960). Elle n'est ni tournée, ni réduite, ni convertie : seuls les points demandés sont calculés.
- `Search.kt` : où chercher ? Ce qui vient de bouger attire le regard (mais pas le décor qui glisse quand le téléphone bouge dans la main), ce qui vient d'être regardé attend son tour, du plus grand carré (toute l'image, pour une main proche) au plus petit (une main à deux mètres ou au bord). Quand rien ne bouge, un regard par seconde suffit.
- `HandWatcher.kt`, `Palms.kt` : une main connue est relue là où elle était, avec un seul petit calcul par image. Le réseau dit aussi s'il est certain de voir une main : devant un visage pris pour un poing il hésite, et le geste ne compte pas.
- `Hands.kt` : 45 mesures (doigts tendus ou pliés, orientation, paume ou dos), puis la moyenne de quatre petits réseaux de neurones (`gestes.bin`, 43 Ko). Le lecteur de gestes d'origine de MediaPipe est trop strict : main un peu penchée, poing ou téléphone tourné, il ne reconnaît presque rien.
- `Gestures.kt` : quand un geste part. Chaque image où on le voit le « charge », et une image floue ne remet pas tout à zéro. ☝️ part presque aussitôt, se refait sans attendre, ou se garde levé : les pages défilent toutes seules.
- `Eyes.kt`, `LiteHandNets.kt`, `Posture.kt` : la caméra, les deux réseaux, et une image toujours droite même quand le téléphone est tourné. La caméra ralentit à 15 images par seconde quand elle ne fait que guetter ✌️, ou si le téléphone chauffe.

| Les mêmes petits films, sur ordinateur | 2.5 | 2.6 |
|---|---|---|
| Main à gauche (19 films) | 37 % | 79 % |
| Main au milieu (37) | 43 % | 62 % |
| Main à droite (18) | 22 % | 72 % |
| Main à moitié sortie de l'image (37) | 0 % | 35 % |
| Main entière, geste tenu 1,2 s (26) | 62 % | 88 % |
| Main entière, geste tenu 0,5 s (28) | 7 % | 46 % |
| Pénombre (48) | 35 % | 40 % |
| Trois ☝️ de suite (35) : défilements obtenus | 0,1 sur 3 | 2,8 sur 3 |
| Attente avant que le geste parte | 0,7 s | 0,4 s (☝️ : 0,2 s) |
| Calcul par seconde de caméra, quand rien ne bouge | 145 à 272 ms | 32 à 36 ms |
| Calcul par seconde de caméra, quand quelqu'un bouge | 297 à 376 ms | 186 à 290 ms |

Les films sont simulés : une main tirée d'une photo que les réseaux testés n'avaient pas vue, posée dans un décor chargé, petite, qui tremble, parfois floue. Ils sont difficiles exprès : ils servent à comparer deux versions, pas à prédire ce qui se passe chez soi. Le calcul est compté sur un cœur d'ordinateur, bien plus rapide que celui d'un téléphone : seul le rapport entre les deux colonnes compte.

En 72 minutes de vidéos de gens qui se servent de leurs mains (langue des signes, jeux, brossage de dents…), 95 gestes sont partis, le plus souvent devant une main qui avait vraiment cette forme. Comptées à l'œil, 12 sont des erreurs (une bouche prise pour un poing, une main qui tient un téléphone à l'oreille) et une dizaine se discutent.

Toute la chaîne (caméra, réseaux, geste, action) a été essayée sur un téléphone virtuel Android 16, mais rien de cela n'a été mesuré sur un vrai téléphone.

Les réseaux de `gestes.bin` ont été appris sur les points de mains tirés de photos [Open Images](https://storage.googleapis.com/openimages/web/index.html) (CC BY 2.0), de l'exemple pierre-papier-ciseaux de MediaPipe, de vidéos Kinetics-600 et du [Sign Language Digits Dataset](https://github.com/ardamavi/Sign-Language-Digits-Dataset) (lycée Ankara Ayrancı Anadolu, Zeynep Dikle et Arda Mavi, Apache 2.0), étiquetés à la main. Aucune photo ni vidéo n'est dans ce dépôt ; `mains.txt`, qui sert aux tests, ne contient que des coordonnées de points.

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
- Télécharger une application n'achète jamais rien : devant un prix, un mot de passe, des conditions à accepter ou l'accord d'un parent, Jarvis s'arrête et laisse la page ouverte. L'IA ne peut télécharger qu'avec un « oui ».
- Le code du téléphone n'est ni demandé, ni retenu, ni contourné : ce qui est prévu attend que l'utilisateur déverrouille.
- Un ordre appris ou montré, refait plus tard, demande l'accord avant un bouton qui engage (envoyer, payer, supprimer…), comme pour l'IA.
- ML Kit envoie d'habitude à Google des statistiques d'utilisation (jamais d'images). Jarvis coupe cet envoi : elles sont effacées sur le téléphone (`AndroidManifest.xml`).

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
| `Eyes.kt`, `LiteHandNets.kt`, `Posture.kt` | Caméra, réseaux qui voient les mains, orientation du téléphone |
| `PhoneControlService.kt`, `PhoneActions.kt`, `Finder.kt`, `Wanted.kt`, `Paths.kt` | Actions sur le téléphone, recherche et appui sur les boutons |
| `SearchBars.kt`, `Music.kt`, `Player.kt`, `Reader.kt` | Barres de recherche, sons et albums, son en cours et paroles, lecture de l'écran en image |
| `Store.kt`, `Errands.kt` | Téléchargements sur le Play Store, ce qui est prévu à une heure donnée |
| `Watcher.kt` | « Regarde-moi faire » : suit les doigts et note les ordres |
| `FineEar.kt` | Écoute précise |
| `Notes.kt`, `Reminders.kt`, `Chat.kt` | Mémoire et routines, rappels, discussion |
| `Gemini.kt`, `Brain.kt`, `AgentHands.kt` | IA et garde-fous |
| `JarvisService.kt` | Service permanent |
| `MainActivity.kt`, `HomePage.kt`, `ChatPage.kt`, `SettingsPages.kt`, `SetupPage.kt`, `HelpPage.kt` | Pages de l'application |
| `Reactor.kt`, `Overlay.kt`, `Theme.kt`, `Parts.kt` | Orbe, bulle, lueur et vitre de la leçon, apparence |

## Inspirations

Les versions 2 viennent de la lecture d'autres assistants ouverts : [KMJ-JARVIS](https://github.com/KMJ-TIPS/KMJ-JARVIS) (orbe qui suit la voix), [ADA V2](https://github.com/nazirlouis/ada_v2) et [Mark-L](https://github.com/FatihMakes/Mark-L) (conversation en direct), [OpenPhoneUse](https://github.com/joungminsung/OpenPhoneUse) et [Panda](https://github.com/Ayush0Chaudhary/blurr) (gestes groupés dans les applications), [Priler/jarvis](https://github.com/Priler/jarvis) et [Dicio](https://github.com/Stypox/dicio-android) (écoute sans Internet), [isair/jarvis](https://github.com/isair/jarvis) (mémoire, enchaînement sans redire le nom). Seules les idées ont été reprises : aucun code n'a été copié.
