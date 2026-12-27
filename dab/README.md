# Moteur DAB+ (DABplay+)

Ces modules viennent de [DABplay+](https://github.com/jvspier/dabplayplus) de jvspier, commit `f935586`
(29/10/2026, version 1.4.0), sous licence **MIT** ([LICENSE](LICENSE)) : ils pilotent directement une clé DAB+ USB
et décodent le DAB+ sur l'autoradio, en Kotlin pur. Seul `driver-rtlsdr`, ajouté par LibreHU, a du code natif.

| Module | Rôle |
|---|---|
| `dab-core` | FIC / FIG, super-trames DAB+, PAD (DLS, DL Plus, diaporama MOT), décodeur MPEG Layer II, annonces |
| `tuner-api` | interfaces `Transport`, `RawTuner`, `ModuleTuner` |
| `driver-dtr100` | clés wRadio **C100 / DTR-100** (`16c0:05dc` : XTRONS USBDAB01, Joying, Pumpkin, Dasaita…), la seule testée en vrai par l'auteur |
| `driver-si4684` | modules **Si4684** (`1a86:5537` : Eonon A503, XFA-DAB220), non testés |
| `driver-siano` | clés **Siano SMS2160** (`187f:0800`, `0700`, `0802`), non testées |
| `driver-rtlsdr` | **LibreHU** (AGPL-3.0-or-later) : clés **RTL2832U / RTL-SDR**, non testées en vrai ; voir ci-dessous |
| `engine` | `DabEngine` : recherche, lecture, suivi de la station, annonces ; ports `Dongle`, `AudioOut`, `Focus`, `EngineLog` |
| `usb-android` | transport USB Android (`UsbDeviceConnection.bulkTransfer`) |
| `audio` | sortie audio (AAC par `MediaCodec`, MP2, PCM) sur `AudioTrack` |
| `data` | liste des stations (`StationStore`, JSON) |
| `logos` | seulement `ImageSniff` (contrôle des images du diaporama) |

Changements pour LibreHU : le module `logos` ne garde que `ImageSniff.kt` (la recherche de logos par okhttp / dnsjava
est retirée), les alias du catalogue de versions sont ceux de LibreHU FM, et la clé RTL-SDR est ajoutée (`DongleKind`,
`DriverRegistry`, `NativeTransport`, `AndroidUsbTransport`). Le reste est tel quel : pour suivre l'amont, recopier les
dossiers depuis `android/` du dépôt d'origine et refaire ces changements. Le branchement à
l'appli (clé, permission USB, source « DAB », écrans) est dans `app/src/main/java/org/librehu/fm/dab/`.

## Clés RTL-SDR (`driver-rtlsdr`)

Une clé RTL2832U ne sait pas décoder le DAB : elle envoie le signal radio brut (2,048 millions d'échantillons par
seconde, 4 Mo/s). `librtldab.so` en tire le FIC et le sous-canal écouté, que le moteur traite comme ceux des autres clés.

- **Démodulateur écrit pour LibreHU** d'après la norme ETSI EN 300 401 (`src/main/cpp/`, C++17, vectorisé) :
  synchronisation, FFT, désentrelacement, Viterbi, toutes les protections EEP-A, EEP-B et UEP. Il ne calcule que les
  symboles de la station écoutée.
- **Accès à la clé** : [librtlsdr](driver-rtlsdr/src/main/cpp/third_party/README.md) (GPL-2.0-or-later) et libusb (LGPL-2.1-or-later),
  dans `third_party/`. L'appli reste sous AGPL-3.0-or-later, compatible.
- **Gain** réglé d'après le niveau reçu ; barres de signal d'après les bits faux avant correction ; les échantillons
  s'arrêtent 3 s après la pause.
- **Alimentation d'antenne** (4,5 V, clés RTL-SDR Blog V3 / V4) : coupée par défaut, page Réception.
- Tuners : R820T / R828D, E4000, FC0012, FC0013. Pas le FC2580.
- **Jamais essayé avec une vraie clé.** Essais avec des signaux fabriqués (bruit, écho, voiture qui roule, horloge
  décalée) : [`host/`](driver-rtlsdr/host/README.md).

### HD Radio

La même clé reçoit aussi le **HD Radio** (NRSC-5, bande FM, Amérique du Nord), jamais en même temps que le DAB+ :
`hd_receiver.cpp` prend 1,488375 million d'échantillons par seconde et les donne à
[nrsc5](driver-rtlsdr/src/main/cpp/third_party/README.md) ; `HdTuner` (Kotlin) rend les programmes annoncés, les titres et
le son. Gain automatique du tuner et du RTL2832U, alimentation d'antenne jamais touchée. Essayé avec l'enregistrement
d'une vraie station, puis avec une vraie clé sur l'autoradio d'un testeur (AC8227L, décembre 2026).

Dans l'appli (`app/src/main/java/org/librehu/fm/hd/`) : `HdRadio` tient la clé dans un seul fil et fait la dernière chose
demandée (écouter sans son, jouer un programme, se reposer) ; `HdSession` décide (proposition, retour en FM, repos) et se
teste avec une station écrite à la main (`HdSessionTest`) ; `DabRadio.connect` donne la clé au HD Radio ou au moteur DAB+,
l'un après l'autre. `HdRadioTest.aRecordedStation` joue l'enregistrement de [`host/`](driver-rtlsdr/host/README.md) :

```bash
RTLDAB_FAKE_DIR=<dossier> RTLDAB_LIB_DIR=<sortie de build.sh>/fake ./gradlew :app:testDebugUnitTest --tests '*HdRadioTest*'
```

### Talkies-walkies PMR446

La clé reçoit aussi les 16 canaux des talkies-walkies sans licence (446,0 à 446,2 MHz), à la place du DAB+ :
`pmr_receiver.cpp` prend 960 000 échantillons par seconde autour de 446,35 MHz, `pmr_dsp.cpp` les traite.

- **Surveillance** des 16 canaux toutes les 17 ms (FFT) : occupé à 8 dB au-dessus du bruit, libre sous 4 dB. Un canal ne
  compte que si c'est bien de la FM étroite, et ne retient l'écoute que s'il porte une voix.
- **Son** du seul canal écouté, 0,2 s après la surveillance : le premier mot est entier et il n'y a pas de souffle à la
  fin. 24 kHz mono, coupe-bas (tonalités CTCSS), niveau réglé tout seul.
- **Écart de la clé** mesuré sur les stations FM au démarrage, gardé pour les fois sans station.
- Écrit pour LibreHU, sans code repris.

Dans l'appli (`app/src/main/java/org/librehu/fm/pmr/`) : `PmrRadio` et `PmrSession`, sur le même modèle que le HD Radio
(`dab/StickReceiver.kt` : le fil qui tient la clé, commun aux deux). Essais : [`host/`](driver-rtlsdr/host/README.md), et
`PmrRadioTest.madeUpTalkies` avec les mêmes variables que ci-dessus.
