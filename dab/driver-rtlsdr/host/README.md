# Essais du pilote RTL-SDR sans clé

`build.sh <dossier>` compile et lance `selftest` (FFT, les 326 protections de l'EN 300 401 dans les deux sens), compile
`decode_iq` (un enregistrement → FIC et sous-canal, avec les mesures), `receiver_test` (le récepteur avec une fausse clé :
canal vide, ensemble, lecture, pause, clé retirée) et `fake/librtldab.so`, la bibliothèque de l'appli avec cette fausse
clé (`fake_rtlsdr.cpp`), pour les tests JVM. Il faut `g++`, `cmake` et un JDK.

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
