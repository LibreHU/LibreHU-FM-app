# Essais du pilote RTL-SDR sans clé

`build.sh <dossier>` compile et lance `selftest` (FFT, les 326 protections de l'EN 300 401 dans les deux sens), compile
`decode_iq` (un enregistrement → FIC et sous-canal, avec les mesures), `receiver_test` (le récepteur avec une fausse clé :
canal vide, ensemble, lecture, pause, clé retirée) et `fake/librtldab.so`, la bibliothèque de l'appli avec cette fausse
clé (`fake_rtlsdr.cpp`), pour les tests JVM. Il compile aussi `hd_receiver_test`, le récepteur HD Radio avec la même
fausse clé. Il faut `g++`, `cmake` et un JDK.

La fausse clé lit `RTLDAB_FAKE_DIR/<kHz>.iq` (I/Q 8 bits non signés, 2,048 Méch/s, en boucle) ; les autres fréquences
donnent du bruit. Rien n'est livré ici : ces fichiers font 4 Mo par seconde. Pour en faire :

1. un son DAB+ : `odr-audioenc -i son.wav -b 80 -r 32000 -c 2 -o son.dabp`
   ([ODR-AudioEnc](https://github.com/Opendigitalradio/ODR-AudioEnc)) ;
2. un multiplex : `odr-dabmux mux.cfg > ens.eti` ([ODR-DabMux](https://github.com/Opendigitalradio/ODR-DabMux)) ;
3. les échantillons : `odr-dabmod ens.eti -f 227360.iq -F u8 -m 1 -g max`
   ([ODR-DabMod](https://github.com/Opendigitalradio/ODR-DabMod)), éventuellement avec bruit, écho et décalage.

`RtlSdrEngineTest` (module `engine`) cherche alors les stations et les joue avec le vrai moteur. Il attend « Test MP2 » sur
un multiplex, et « Test DAB+ », « Test DAB+ EEP-B », « Test MP2 UEP » sur un autre ; sans `RTLDAB_FAKE_DIR` il est sauté.
Il faut **20 s d'enregistrement au moins** pour ce dernier : quand la fausse clé reprend au début, le décodeur perd une
demi-seconde (entrelacement temporel coupé) et la réception passe à « faible », ce qui fait échouer le test :

```bash
RTLDAB_FAKE_DIR=<dossier des .iq> RTLDAB_LIB_DIR=<dossier>/fake ./gradlew :engine:test --tests '*RtlSdrEngineTest*'
```

## HD Radio (NRSC-5)

La fausse clé donne alors ses échantillons à 1,488375 Méch/s. nrsc5 fournit un enregistrement d'une vraie station avec deux
programmes ; il n'est pas livré ici :

```bash
curl -L https://github.com/theori-io/nrsc5/raw/7f9176065a72563c580b3e887300c238ee85cd9e/support/sample.xz | xz -d > <dossier>/90500.iq
```

```bash
RTLDAB_FAKE_DIR=<dossier> <sortie de build.sh>/hd_receiver_test 90500
```

Le test vérifie : silence et aucune annonce sur un canal vide, station trouvée et programmes annoncés, son des deux
programmes sans trou, rien de l'ancienne station après un changement de fréquence, 20 changements rapides, pause et
reprise, clé retirée. `RTLDAB_FAKE_SPEED=2` fait défiler l'enregistrement deux fois plus vite.

`HdTunerTest` (module `driver-rtlsdr`) passe par la bibliothèque et le code Kotlin ; il est sauté sans enregistrement :

```bash
RTLDAB_FAKE_DIR=<dossier> RTLDAB_LIB_DIR=<sortie de build.sh>/fake ./gradlew :driver-rtlsdr:test --tests '*HdTunerTest*'
```

## PMR446

`pmr_test` fabrique lui-même ses signaux (16 canaux, clé décalée de 38 ppm, bruit, stations FM pour mesurer ce décalage).
Sans argument (lancé par `build.sh`), il contrôle le traitement seul : son d'un talkie fort ou faible, canal voisin 16 dB plus
fort, tonalité CTCSS coupée, bruit reconnu, décalage de fréquence retrouvé. Avec un dossier (55 Mo y sont écrits), il fait
aussi tourner le récepteur entier avec la fausse clé :

```bash
RTLDAB_FAKE_SPEED=4 <sortie de build.sh>/pmr_test <dossier>
```

Il vérifie alors : chaque appel entendu du premier au dernier mot et sans souffle à la fin, réponse sur le même canal,
talkie dans une voiture qui roule, deux canaux occupés à la fois, parasite et porteuse muette ignorés, un seul canal,
changements rapides, pause et reprise, aucune station FM captée, clé retirée.

`PmrTunerTest` (module `driver-rtlsdr`) passe par la bibliothèque et le code Kotlin, avec les mêmes échantillons :

```bash
RTLDAB_FAKE_DIR=<dossier> RTLDAB_LIB_DIR=<sortie de build.sh>/fake ./gradlew :driver-rtlsdr:test --tests '*PmrTunerTest*'
```
