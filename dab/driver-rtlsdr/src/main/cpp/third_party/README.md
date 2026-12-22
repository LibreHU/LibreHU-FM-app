# Code tiers de librtldab.so

| Dossier | Projet | Version | Licence |
|---|---|---|---|
| `librtlsdr/` | [rtl-sdr-blog](https://github.com/rtlsdrblog/rtl-sdr-blog) (fork de [rtl-sdr](https://gitea.osmocom.org/sdr/rtl-sdr) d'Osmocom, avec la clé RTL-SDR Blog V4) | commit `81c394da3c97542734d16899d8b34c2fb62d76ba` (10/12/2026) | GPL-2.0-or-later (`librtlsdr/COPYING`) |
| `libusb/` | [libusb](https://github.com/libusb/libusb) | étiquette `v1.0.30`, commit `87a55632db62c9bdc58cd31d3ccfa673f1bb017f` | LGPL-2.1-or-later (`libusb/COPYING`) |
| `nrsc5/` | [nrsc5](https://github.com/theori-io/nrsc5) (HD Radio, NRSC-5) | 3.3.0, commit `7f9176065a72563c580b3e887300c238ee85cd9e` | GPL-3.0-or-later (`nrsc5/LICENSE`, `nrsc5/COPYING.GPL-3`) |
| `faad2/` | [FAAD2](https://github.com/knik0/faad2) avec le correctif HDC de nrsc5 (`support/faad2-hdc-support.patch`) | 2.11.2, commit `673a22a3c7c33e96e2ff7aae7c4d2bc190dfbf92` | GPL-2.0-or-later (`faad2/COPYING`) |

Seuls les fichiers compilés sont ici, sans changement pour libusb. Changements dans librtlsdr (`src/librtlsdr.c`,
`include/rtl-sdr.h`) :

- `rtlsdr_open_fd()` : ouvre la clé par le descripteur de fichier d'Android (`UsbDeviceConnection.getFileDescriptor()`,
  `libusb_wrap_sys_device`), une appli Android n'ayant pas le droit de chercher les clés elle-même ;
- le tuner **FC2580** est retiré : `tuner_fc2580.c` n'a pas d'en-tête de licence. Les clés qui l'ont sont refusées avec
  un message.

Changement dans nrsc5 : `nrsc5_set_audio_off()` (`include/nrsc5.h`, `nrsc5.c`, `private.h`, `output.c`), pour ne pas décoder
le son des programmes que personne n'écoute. FFTW n'est pas ici : `../hd/fftw3.h` en donne les quelques fonctions utilisées
par nrsc5, faites avec la FFT du récepteur DAB.

Mettre à jour : recopier les mêmes fichiers, refaire ces changements, puis `host/build.sh` et les tests.
