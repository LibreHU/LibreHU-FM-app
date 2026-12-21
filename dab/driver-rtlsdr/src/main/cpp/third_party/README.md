# Code tiers de librtldab.so

| Dossier | Projet | Version | Licence |
|---|---|---|---|
| `librtlsdr/` | [rtl-sdr-blog](https://github.com/rtlsdrblog/rtl-sdr-blog) (fork de [rtl-sdr](https://gitea.osmocom.org/sdr/rtl-sdr) d'Osmocom, avec la clé RTL-SDR Blog V4) | commit `81c394da3c97542734d16899d8b34c2fb62d76ba` (10/12/2026) | GPL-2.0-or-later (`librtlsdr/COPYING`) |
| `libusb/` | [libusb](https://github.com/libusb/libusb) | étiquette `v1.0.30`, commit `87a55632db62c9bdc58cd31d3ccfa673f1bb017f` | LGPL-2.1-or-later (`libusb/COPYING`) |

Seuls les fichiers compilés sont ici, sans changement pour libusb. Changements dans librtlsdr (`src/librtlsdr.c`,
`include/rtl-sdr.h`) :

- `rtlsdr_open_fd()` : ouvre la clé par le descripteur de fichier d'Android (`UsbDeviceConnection.getFileDescriptor()`,
  `libusb_wrap_sys_device`), une appli Android n'ayant pas le droit de chercher les clés elle-même ;
- le tuner **FC2580** est retiré : `tuner_fc2580.c` n'a pas d'en-tête de licence. Les clés qui l'ont sont refusées avec
  un message.

Mettre à jour : recopier les mêmes fichiers, refaire ces deux changements, puis `host/build.sh` et les tests.
