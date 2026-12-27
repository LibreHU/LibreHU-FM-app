# LibreHU FM

Radio FM **et radio internet** (voir [Radio internet](#radio-internet)) pour autoradios Autochips AC8257 (Jancar UJC201)
et autres appareils MediaTek, au style des interfaces voiture (thème sombre, grosses cibles tactiles), avec **widget**
pour le lanceur
[LibreHU-Launcher](https://github.com/LibreHU/LibreHU-Launcher-App).

- Puce FM interne MediaTek (combo **MT6631**) pilotée par `/dev/fm`, via le JNI FM d'AOSP (Apache 2.0, voir
  [app/src/main/cpp/fmr/README.md](app/src/main/cpp/fmr/README.md)). Les codes ioctl sont les mêmes que ceux de
  l'app radio Jancar d'origine.
- Son : comme l'app radio Jancar, **patch audio matériel** tuner FM → haut-parleur (le son ne passe pas par l'app,
  une piste muette garde le flux média actif) ; à défaut, source de capture `RADIO_TUNER` recopiée vers un flux
  média (méthode « render » d'AOSP FMRadio). Le pilote MediaTek coupe le son de la puce pendant un accord, une
  recherche ou un balayage : comme `FmService.tuneStation` d'AOSP, l'appli le rétablit après chacun (sinon silence
  jusqu'à pause / lecture).
- AC8257 : structure d'accord et unités du pilote `/dev/fm` de l'AC8257 (détecté par `ro.mediatek.platform`),
  relevées dans la `libfmjni.so` de Jancar.
- **Logo de la station** : recherché par le nom RDS dans [Radio Browser](https://www.radio-browser.info)
  (base ouverte), seulement si le nom correspond, puis gardé en cache par fréquence ; affiché dans l'app, le widget,
  la notification et la carte média du lanceur. Nécessite Internet la première fois. Les noms RDS (8 caractères,
  souvent abrégés) sont rapprochés : « ICIVAUCL » trouve « ici Vaucluse » (ou son ancien nom « France Bleu
  Vaucluse »), « RTV FM » trouve « RTV » ou « Radio RTV ». Une station absente de Radio Browser : **toucher le
  logo** pour choisir une image pour cette fréquence (ou revenir au logo automatique).
- Recherche ▲▼, pas de 0,1 MHz (0,2 MHz aux Amériques), balayage de la bande, favoris.
- **Bande et région** (Paramètres) : limites de la bande, pas d'accord, désaccentuation et noms des types de programme
  de la région, choisis d'après le pays (celui des logos, sinon celui de l'autoradio) ou à la main :
  - Europe, Afrique, Asie : 87,5–108 MHz, pas de 100 kHz, désaccentuation 50 µs, types de programme RDS ;
  - Amériques et Corée du Sud : 87,5–107,9 MHz sur les dixièmes impairs (87,9, 88,1…), pas de 200 kHz,
    désaccentuation **75 µs**, types de programme **RBDS** (Rock, Top 40, Talk…) ;
  - Brésil : **bande étendue** 76,1–107,9 MHz sur les dixièmes impairs (canaux 5 et 6 rendus à la radio, émetteurs
    depuis mai 2021), pas de 200 kHz, 75 µs, types de programme RDS ; à choisir à la main au Chili (76–108 MHz annoncé
    en 2023) ;
  - Japon : 76–95 MHz, pas de 100 kHz, 50 µs.

  Sources : articles Wikipédia [FM broadcast band](https://en.wikipedia.org/wiki/FM_broadcast_band) et
  [FM broadcasting](https://en.wikipedia.org/wiki/FM_broadcasting), [Radio Data System](https://en.wikipedia.org/wiki/Radio_Data_System)
  (types de programme RDS et RBDS). La désaccentuation est envoyée au pilote de l'AC8257 à la mise en marche
  (`fm_tune_parm.deemphasis`) : avant, l'appli imposait 50 µs partout, d'où des aigus trop forts et plus de souffle
  sur les stations américaines, émises avec une préaccentuation de 75 µs. Un changement de région redémarre la radio.
  **Essai (02/11/2026)** : région Amériques et RDS américain (RBDS) parfaits chez Reo Au In, aux États-Unis.
- **RDS** décodé par la puce FM : nom de station, radiotexte, type de programme (PTY), TP / TA, fréquences
  alternatives (AF, option), nommage automatique des favoris. Le pilote FM de l'AC8257 rend un enregistrement RDS de
  720 octets (balises RT+ en plus) : l'appli, qui en demandait 688, n'en recevait aucun. Elle reconnaît maintenant
  les deux formats à la longueur rendue (analyse et premier correctif : Reo Au In).
  - **Accents** : le texte suit la table de caractères du RDS (EN 50067, annexe E : 0x82 = é, 0x8B = Ç, 0xA9 = €…) ;
    la bibliothèque native remplaçait tout octet au-dessus de 0x7E par une espace (« Vous  coutez »).
  - **RT+** (option, activée par défaut) : artiste et titre balisés par la station dans le radiotexte, affichés à la
    place du radiotexte sous le nom de la station, sur le widget, la notification et la carte média du lanceur
    (« Michael Jackson – Billie Jean »). Le pilote décode les balises (application 0x4BD7) ; l'appli les découpe
    dans le texte (type 1 = titre, 4 = artiste, longueur codée = nombre de caractères moins un).
  - **Indicatif d'appel (États-Unis)** : calculé depuis le code PI selon la norme NRSC-4-B (annexe D : quatre lettres
    K / W, table des stations à trois lettres, réseaux NPR / CBC), affiché à côté du type de programme, et comme nom
    de la station quand elle n'envoie pas de PS. Seulement pour les États-Unis et leurs territoires : le Canada et le
    Mexique attribuent leurs codes PI autrement, et les réémetteurs (*translators*) ont des codes au hasard.
  - **Radiotexte étendu (eRT)** : texte UTF-8 (ou UCS-2) de 128 octets pour les écritures absentes du RDS (arabe,
    chinois, cyrillique…), application 0x6552. Le pilote ne le décode pas : l'appli lit les groupes RDS bruts
    (`FM_IOCTL_RDS_GET_LOG`) et le reconstruit ; il remplace le radiotexte quand la station en envoie un.
- **Réception** : **barres de signal** (RSSI du pilote en dBm, environ 17 / 27 / 37 / 47 dBµV par barre) et **ST**
  quand la station passe en stéréo ; **mono forcé** (moins de souffle sur les stations faibles) ; **recherche des
  stations fortes seulement** (« Local », seuil d'environ 25 dBµV au lieu de -4 dBµV, le réglage MediaTek, « DX »).
  Le mono forcé demande le noyau LibreHU **r146** ou plus récent, avec ses modules : la couche de compatibilité
  32 bits du pilote FM ne transmettait pas `FM_IOCTL_SETMONOSTERO` (ni `FM_IOCTL_RESTORE_SEARCH`, la remise en état
  après un balayage) ; l'appli le signale si le pilote refuse. **Ampli d'antenne** (option, activé par défaut) :
  l'antenne est alimentée (GPIO 110 + commande MCU `43`) pendant que la puce FM est allumée ; à couper avec une
  antenne passive. D'après l'essai de **Reo Au In** (ampli coupé par LibreHU-service et la commande MCU `43`), la
  réception FM est meilleure sans l'ampli sur son autoradio : à couper aussi si la réception est saturée ou bruitée.
  Réglage affiché seulement dans l'édition `librehu-service` (LibreHU-service, API 2) : avec Jancar ivi-services,
  c'est ivi-services qui décide à l'ouverture de la radio.
- **Annonces trafic (TA, option)** : pendant une annonce de la station (TP et TA), volume plein si la radio joue
  (baissée par une autre appli) ; si vous écoutez autre chose, la radio reste allumée sans son (« veille », notification
  avec une touche Arrêter), prend la main pendant l'annonce (l'autre appli se met en pause) puis la rend. 10 minutes au
  plus par annonce (drapeau TA bloqué). Pas avec Jancar ivi-services, qui arbitre lui-même les sources.
- **Heure RDS (option)** : l'horloge de l'autoradio est réglée sur l'heure envoyée par la station (groupe 4A, UTC)
  quand elle s'écarte de plus d'une minute, après deux heures cohérentes à une minute d'intervalle. Installation
  privilégiée (permission `SET_TIME`) ou root (`date`).
- **Alerte (type de programme 31)** : bandeau rouge et notification prioritaire quand la station diffuse une alarme
  (RDS) ou une alerte d'urgence (RBDS).
- **Titres entendus** (Paramètres) : artiste et titre du RT+ / eRT+ avec l'heure et la station, 100 derniers.
- **eRT+** : artiste et titre balisés dans le radiotexte étendu (application 0x4BD8), comme le RT+ du radiotexte.
- **Logo des stations américaines** cherché avec l'indicatif (stable) plutôt qu'avec le PS, que beaucoup de stations
  font défiler.
- **Paramètres** (roue dentée ; **Menu** dans la bêta) : RDS (dont RT+, annonces trafic, heure), bande et région, réception, chemin audio (automatique / patch matériel / recopie), logos : serveur Radio
  Browser (automatique, miroir de la liste officielle ou URL personnalisée), pays, **bibliothèque hors ligne**
  (téléchargement des logos des stations du pays, les plus populaires ou toutes) et mode hors ligne.
- `MediaSession` : touches au volant, notification, carte « média » du lanceur.
- **Thème clair / sombre** : suit le lanceur [LibreHU Launcher](https://github.com/LibreHU/LibreHU-Launcher-App)
  (y compris le mode automatique selon les feux et la couleur d'accent), sinon le thème sombre d'Android.
- Widget : station, radiotexte, précédente / lecture / suivante, clair / sombre et couleur d'accent du lanceur.
- Son des autres applis préservé : l'app n'envoie jamais `AudioFmPreStop=1` au HAL audio MediaTek (ce paramètre coupe
  le flux média de la sortie principale, donc tout le son d'Android et l'AUX) et le remet à 0 au démarrage et à
  l'arrêt de la radio.

## Radio internet

Onglets **FM / HD / DAB+ / Internet** en haut de l'écran (HD et DAB+ avec leur clé USB) : la même
appli joue la FM ou une station internet, une seule à la fois, derrière la même session média (carte du lanceur,
touches du volant, widget, notification, LibreHU EasySource).

Pensé pour la voiture : sélecteurs, touches d'icône, filtres du catalogue, lignes, propositions et
touches des fenêtres se touchent sur au moins **76 dp**, la taille minimale de Google pour un écran de voiture
([Design for Driving, Sizing](https://developers.google.com/cars/design/android-auto/design-system/sizing)). Rendus
vérifiés (Compose sur la JVM) en 1280×720, 1024×600 et sur un téléphone de 360 dp, avec la police normale et à 130 % ;
pas encore essayé sur l'autoradio.

| | |
|---|---|
| ![Radio internet](docs/screenshots/internet.png)<br>Radio internet | ![Catalogue](docs/screenshots/internet-catalog.png)<br>Catalogue |

Captures rendues le 22/12/2026 (Compose sur la JVM, 1280×720, 160 dpi, en français) avec la liste française de Radio
Browser ; logos des stations désactivés pour la capture.

- **Lecteur** : [Media3 ExoPlayer](https://developer.android.com/media/media3/exoplayer/supported-formats) (MP3, AAC /
  HE-AAC, Opus, Vorbis, FLAC, flux HLS). Le titre envoyé par le flux (métadonnées ICY des serveurs SHOUTcast / Icecast,
  [`IcyInfo`](https://developer.android.com/reference/androidx/media3/extractor/metadata/icy/IcyInfo)) s'affiche
  comme le RT+ de la FM ; codec et débit réellement reçus sous le nom. Tampon de 15 à 60 s et **reconnexion
  automatique** après une coupure (tunnel, pas de réseau) : 2, 4, 8, 15 s puis toutes les 30 s tant que la station est
  demandée, et **tout de suite quand le réseau revient** (réseau validé par Android). Focus audio géré par le lecteur
  (pause pendant un appel, volume baissé pendant un guidage). Les titres envoyés par le flux vont dans les **Titres
  entendus** (Paramètres), avec le nom de la station.
- **Mes radios** : les stations enregistrées, en grandes touches avec leur logo, puis **Écoutées récemment** (les 10
  dernières écoutées plus de 20 s sans être enregistrées).
- **Ajouter à la main** (en bas de *Mes radios*) : **Ajouter une station** = adresse du flux, ou d'une liste **M3U / M3U étendu /
  PLS** (le lien « écouter » d'une station), lue à chaque lecture (une station qui change de serveur garde le même lien) ;
  **Importer** = fichier M3U ou PLS (clé USB, mémoire interne) : chaque station du fichier est
  ajoutée, avec le nom de `#EXTINF` ou `TitleN`. Un `.m3u8` qui est un flux HLS (`#EXT-X-`) est joué comme tel. Appui
  long sur une station : la retirer. Flux `http://` acceptés (beaucoup de radios n'ont pas de https). **Logo** : celui
  du catalogue, ou une image de l'autoradio choisie pour la station (toucher le logo), comme pour la FM ; retour au logo automatique au même endroit.
- **Catalogue** (ouvert d'office tant que rien n'est enregistré) : la liste de
  [Radio Browser](https://www.radio-browser.info) (base communautaire, déjà utilisée pour les logos) du pays des réglages,
  les plus écoutées en premier.
  - **Gardée sur l'autoradio** : téléchargée en une fois (environ 4 Mo pour la France), rangée dans un fichier compact
    (environ 0,7 Mo), puis affichée tout de suite à chaque ouverture, même sans internet. Au bout d'une semaine, elle est
    téléchargée à nouveau en arrière-plan pendant que l'ancienne reste à l'écran ; bouton Actualiser dans les filtres. Les logos des
    listes sont gardés aussi (800 au plus).
  - **Une seule recherche** : nom, genre ou région, sans se soucier des accents (« jazz bretagne »). Les noms passent
    avant les genres et les régions.
  - **Filtres** (la touche à droite de la recherche) : genre, région, pays. Repliés, ils laissent la place aux stations, et une ligne rappelle
    le choix avec la touche qui l'enlève. Le pays du catalogue ne change pas la bande FM.
  - **Le retour est immédiat** : même onglet, mêmes filtres, même endroit de la liste tant que l'appli tourne.
  - **Précédent / suivant** (écran, volant) suivent la liste où la station a été choisie : le catalogue tel qu'il était
    affiché, sinon les stations enregistrées ;
  - **par région** : champ « state » de Radio Browser, écritures fusionnées (« Ile de France » = « Île-de-France ») ;
    le pays lui-même, « Europe » et les stations sans région sont rangés dans **Nationales / sans région**. Relevé du
    02/11/2026 : une station française sur cinq seulement a une région (760 sur 3 547) ; les grands réseaux nationaux
    n'en ont pas. La liste étant communautaire, une région manquante se corrige sur radio-browser.info ;
  - **par genre** : étiquettes de Radio Browser, les 60 plus utilisées d'au moins 3 stations (jazz, rock, news… et réseaux) ;
    celles qui ne disent pas un genre (pays, « webradio », codec) sont laissées de côté, les doublons réunis
    (« 80's » = « 80s ») ;
  - **une ligne par station** : ses différents flux (France Inter en a 8 : AAC 192, MP3 128…) sont regroupés et celui
    joué suit le réglage de **qualité** ; un toucher joue, l'étoile enregistre. L'appli signale chaque lecture à Radio
    Browser (`json/url/<id>`, demandé par sa documentation pour classer les stations).
- **Qualité** (Réglages → Radio internet) : **Meilleur son** (FLAC en premier, puis le plus haut débit, AAC / Opus
  comptés 1,5 fois le MP3) ou **Moins de données** (plus petit débit, 48 kbit/s au moins). Repères : 128 kbit/s ≈ 58 Mo
  par heure, 320 kbit/s ≈ 144 Mo, FLAC 300 à 450 Mo. La sortie d'Android vers la puce son de l'UJC201 (BD37534,
  analogique) est en stéréo 48 kHz / 16 bits : au-delà de la qualité CD, rien ne s'entend en plus.
- **Passer de la FM à internet** (Réglages → Radio internet, activé par défaut) : pendant l'écoute FM, quand la station
  (nom RDS, ou indicatif aux États-Unis) existe aussi sur internet **et** qu'internet marche (réseau validé), l'écran FM
  propose « Aussi sur internet (AAC 192 kbit/s) : écouter son flux » ; un toucher bascule, et « Revenir en FM » ramène
  la fréquence. Recherche dans le catalogue gardé, sinon par nom sur Radio Browser (comme les logos). **Seulement sur
  un nom sans doute** : deux stations presque aussi proches du nom RDS tronqué à 8 caractères (« FRANCE I » : France
  Info ou France Inter ?) = rien n'est proposé. Essai sur la liste française (02/11/2026) : 15 noms RDS courants sur 20
  trouvent leur flux (FIP, RTL, Skyrock, Europe 1, Mouv', Nostalgie en AAC 320…) ; les abréviations (« FRINTER »)
  et les noms ambigus (« NRJ ») ne proposent rien.
- **Appli téléphone (Bridge)** : page radio : marche / arrêt de la source jouée, choix **FM / Radio internet**, choix
  de la **station internet** enregistrée ; page des réglages : qualité et proposition du flux.
- **Limites** : les annonces trafic (TA) ne se font qu'en FM (la puce FM est éteinte pendant une station internet) ;
  la « HD Radio » américaine (numérique sur la bande FM) demande une clé RTL-SDR, voir plus bas : l'UJC201 n'a pas de
  puce pour elle.

## HD Radio (clé RTL-SDR, bêta)

En Amérique du Nord, beaucoup de stations FM émettent aussi en numérique sur la même fréquence (norme NRSC-5) : le
programme principal (HD1) et parfois d'autres (HD2, HD3…). La puce FM de l'autoradio ne sait pas les recevoir ; une clé
**RTL-SDR** le fait à côté d'elle, avec une antenne FM. Demande et notes de réception de **Reo Au In**.

- **Pendant que la FM joue**, la clé écoute la même fréquence sans bruit. Un signal numérique avec au moins un programme
  annoncé : la carte FM propose **« Passer en HD Radio »**. Sans signal au bout de 15 s, la clé se repose 45 s, puis
  essaie encore.
- **En HD Radio** : la puce FM s'éteint, puis le programme joue. L'onglet **HD** montre les programmes annoncés par la
  station (rien d'inventé), leur titre, le nom de la station et le signal ; ⏮ ⏭ et les touches du volant vont d'un
  programme à l'autre, puis aux stations FM. Toucher la barre de fréquence revient en FM sur la fréquence choisie.
- **Signal perdu 2 s**, clé débranchée ou en panne : la FM de la même station reprend. Une perte plus courte est
  attendue. Pendant un appel, rien ne change de source.
- La clé sert au HD Radio, au DAB+ **ou** au PMR, un seul à la fois ; deux clés servent au DAB+ et à un autre.
- Affiché avec la bande **Amériques** seulement ; réglage « HD Radio (RTL-SDR) », page Réception.
- Antenne : celle de la voiture par un répartiteur, ou une autre. La clé n'alimente jamais la sienne en HD Radio.
  Avec ivi-services, l'antenne de la voiture n'est alimentée que si la puce FM joue : une antenne amplifiée partagée
  peut perdre le signal au passage en HD Radio, et la FM revient après 2 s. Il faut alors une antenne à part.
  Antenne partagée et parasites : voir [Une seule radio à la fois](#une-seule-radio-à-la-fois-antenne-partagée).
- **État** : décodage essayé avec l'enregistrement d'une vraie station (deux programmes, sons et titres), écrans rendus
  sur la JVM. **Marche avec une vraie clé sur l'autoradio d'un testeur** (AC8227L, décembre 2026 : HD1 joué) ; pas
  encore essayé sur l'UJC201, charge du processeur pas mesurée. Le journal (Réglages → Exporter) contient les lignes `LibreHU-HD` : temps d'accroche, qualité du signal
  (MER, erreurs), pertes d'échantillons, niveau du son.

« HD Radio » est une marque de Xperi et de sa filiale iBiquity Digital ; LibreHU n'a aucun lien avec elles.

## Talkies-walkies PMR446 (clé RTL-SDR, bêta)

L'appli écoute les **talkies-walkies sans licence** du commerce (PMR446) avec la même clé **RTL-SDR** que le DAB+ et le
HD Radio. **Écoute seule** : la clé ne sait pas émettre.

- **16 canaux**, de 446,00625 à 446,19375 MHz tous les 12,5 kHz. L'écran **PMR** les montre tous, avec ceux où quelqu'un
  parle : la clé les surveille ensemble.
- **« Tous les canaux »** joue le canal où quelqu'un parle, attend la réponse 2 s, puis en cherche un autre. Toucher un
  numéro n'écoute que celui-là. ⏮ ⏭ et les touches du volant vont d'un canal à l'autre.
- **Silence** quand personne ne parle. Les parasites et une porteuse sans voix ne sont pas joués.
- L'écart de fréquence de la clé (quelques dizaines de millionièmes, plusieurs kHz à 446 MHz) est mesuré tout seul sur les
  stations FM au démarrage, en une seconde ou deux.
- La FM, le DAB+ et Internet se taisent pendant l'écoute ; une station choisie reprend la main. Clé débranchée : l'écoute
  reprend quand elle revient. La voiture ne redémarre jamais sur les talkies : elle serait muette.
- Affiché avec la bande **Europe, Afrique, Asie** : la bande PMR446 est celle des pays de la CEPT. En Amérique du Nord et
  au Japon, les talkies sont sur d'autres fréquences.
- **Antenne** : environ **17 cm** (un quart d'onde à 446 MHz), dehors ou près d'une vitre. L'antenne FM de la voiture
  n'est pas faite pour cette bande. L'appli ne met jamais l'alimentation d'antenne de la clé pour les talkies.
- **Portée** : les talkies émettent 0,5 W au plus ; souvent quelques centaines de mètres en ville, plus en terrain dégagé.
- **Limites** : talkies **analogiques** seulement (pas de dPMR ni de DMR). Les sous-codes CTCSS et DCS ne sont pas
  filtrés : tout le canal s'entend.
- **Vie privée** : ces échanges sont privés. L'appli n'enregistre aucun son et n'en partage aucun ; le dernier appel
  (canal, heure) n'est qu'à l'écran, jamais gardé. Ne pas enregistrer ni répéter ce qui est entendu ; la règle dépend
  du pays, à vérifier chez soi.
- **État** : essayé sur PC avec des signaux fabriqués (voix, voiture qui roule, parasites) et la vraie bibliothèque de
  l'appli. **Pas encore essayé avec une vraie clé et de vrais talkies.** Le journal (Réglages → Exporter) contient les
  lignes `LibreHU-PMR` : écart de la clé et, à l'arrêt, nombre d'appels, durée totale et niveaux du signal (ni canal ni
  heure de chaque appel).

Sources : [PMR446](https://en.wikipedia.org/wiki/PMR446) (canaux, puissance, pays),
[Arcep, décision 2019-0300](https://www.arcep.fr/uploads/tx_gsavis/19-0300.pdf) (bande 446,0 à 446,2 MHz en France).

### Une seule radio à la fois (antenne partagée)

Réglages → Réception, coupé par défaut. Pour une clé (HD Radio, DAB+ ou PMR) branchée sur la **même antenne** que la FM :
un testeur entend des parasites quand les deux reçoivent en même temps.

| Ce qui joue | Puce FM | Clé, option coupée | Clé, option activée |
|---|---|---|---|
| FM | allumée | allumée | **fermée, tuner éteint** |
| HD Radio, DAB+ ou PMR | éteinte | allumée | allumée |
| Internet | éteinte | allumée | **fermée, tuner éteint** |

- La puce FM est éteinte pendant le HD Radio, le DAB+ et le PMR, option activée ou non : l'option ne change que la clé.
- **Ce qu'elle coûte** : la FM ne propose plus le HD Radio d'elle-même. L'onglet HD garde sa touche lecture : la FM se
  coupe, la clé cherche la station (10 s au plus), et la FM revient s'il n'y a pas de signal.
- **Recherche des stations DAB+** pendant la FM : la FM se tait, puis reprend à la fin.
- **Limites** : les deux peuvent se chevaucher moins d'une seconde au changement. L'appli ne débranche pas le câble : un
  répartiteur qui perd du signal le perd toujours. Tuner éteint : vérifié dans le pilote RTL-SDR ; les autres clés sont
  fermées aussi, sans certitude sur leur tuner. Pas encore essayée sur un autoradio.

## Radio DAB+ (clé USB)

Onglet **DAB+** entre FM et Internet, et rubrique **DAB+** du menu (même sans clé : elle dit quelles clés marchent).
Moteur : [DABplay+](https://github.com/jvspier/dabplayplus) de jvspier
(licence MIT, Kotlin pur), repris dans [`dab/`](dab/README.md) : la clé envoie le multiplex brut, l'autoradio décode
(FIC, super-trames DAB+ en AAC par `MediaCodec`, MP2 pour le DAB). Pour les clés RTL-SDR, qui n'envoient que le signal
radio, LibreHU ajoute son propre démodulateur ([`dab/driver-rtlsdr`](dab/README.md#clés-rtl-sdr-driver-rtlsdr)).

| Clé | USB | État |
|---|---|---|
| wRadio **C100 / DTR-100** (XTRONS USBDAB01, Joying, Pumpkin Y0251, Dasaita…) | `16c0:05dc` | testée sur autoradio par l'auteur de DABplay+ ; pas encore sur l'UJC201 |
| **Si4684** (Eonon A503, XFA-DAB220) | `1a86:5537` | non testée |
| **Siano SMS2160** (Rhine800, Denver TDMB) | `187f:0800`, `0700`, `0802` | non testée |
| **RTL2832U / RTL-SDR** (clés TNT, RTL-SDR Blog V3 et V4, NOXON DAB Stick… ; tuner R820T, R828D, E4000, FC0012, FC0013) | `0bda:2832`, `0bda:2838` et 40 autres | **bêta**, essayée avec des signaux fabriqués seulement, jamais avec une vraie clé |
| Siano SMS2270 « Rio », clés vues comme une clé USB de stockage (AP8224, Dension) | — | non prises en charge |

- **Brancher** : Android demande l'accès à la clé (cocher « utiliser par défaut » : plus de question aux démarrages
  suivants). La première fois, recherche automatique de la bande III (canaux 5A à 13F) ; ⟳ la relance. L'antenne DAB
  se branche sur la prise SMA ou MCX de la clé. Antenne active sur une clé RTL-SDR Blog V3 / V4 : « Alimentation de
  l'antenne DAB+ », page Réception (coupée par défaut). Même antenne que la FM :
  [Une seule radio à la fois](#une-seule-radio-à-la-fois-antenne-partagée).
- **Écouter** : favoris (étoile) puis toutes les stations, ⏮ ⏭ et touches du volant d'une station à l'autre (favoris
  d'abord), texte de la station (DLS ; les « Artiste – Titre » vont dans l'historique des titres), image du diaporama,
  barres de signal, multiplex et débit ; **suivi de la station** sur un autre multiplex quand le signal se perd,
  reprise après une coupure de la clé (démarrage du moteur), **annonces trafic** avec le réglage TA de la radio.
- Même session média que la FM et internet : carte du lanceur, widget, notification, page radio de l'appli
  téléphone (source DAB+, station, recherche).
- Limites : rendu vérifié avec Paparazzi (captures ci-dessous, données d'exemple) mais **pas encore essayé sur
  l'autoradio** (aucune clé ici) ; le DAB+ ne couvre pas encore toute la France.

| | |
|---|---|
| ![DAB+](docs/screenshots/dab.png)<br>DAB+ | ![DAB+ sans clé](docs/screenshots/dab-no-dongle.png)<br>DAB+ sans clé |

## Captures d'écran

| | |
|---|---|
| ![Écran principal](docs/screenshots/main.png)<br>Écran principal | ![Stations](docs/screenshots/stations.png)<br>Stations |
| ![Réglages](docs/screenshots/settings.png)<br>Réglages | ![Réglages (2)](docs/screenshots/settings-2.png)<br>Réglages (2) |
| ![Réglages (3)](docs/screenshots/settings-3.png)<br>Réglages (3) |   |

Captures sur l'émulateur Android 11 (1280×720, 160 dpi comme l'autoradio), sans autoradio branché : les valeurs du véhicule et de la MCU sont vides. Écran principal et Stations : rendus Paparazzi du 03/11/2026 (données d'exemple), en attendant l'action Screenshots. Refaites-les avec l'action **Screenshots** de [LibreHU-OTA-app](https://github.com/LibreHU/LibreHU-OTA-app/tree/main/screenshots). Galerie : [librehu.github.io/screenshots/fm.html](https://librehu.github.io/screenshots/fm.html).

## Branches

Cette branche : **`ivi`** (Jancar ivi-services).


| Branche | Intégration autoradio |
|---|---|
| `main` | aucune (Android générique) |
| `ivi` | Jancar **ivi-services** : `IRadio.open/close` (source radio active, alimentation d'antenne) |
| `librehu-service` | [LibreHU-service](https://github.com/LibreHU/LibreHU-service) : alimentation d'antenne (ampli d'antenne, réglable) |

## Installation (obligatoirement en app privilégiée)

`/dev/fm` appartient au groupe `media` (permission `ACCESS_BROADCAST_RADIO`), le patch audio exige
`MODIFY_AUDIO_ROUTING` et l'API cachée `AudioManager.createAudioPatch` (liste blanche dans le fichier XML), la
capture `RADIO_TUNER` exige `CAPTURE_AUDIO_OUTPUT` : permissions réservées aux apps privilégiées. Avec root ou en reconstruisant la ROM :

```
adb root && adb remount
adb shell mkdir -p /system/priv-app/LibreHU-FM
adb push LibreHU-FM-librehu-service.apk /system/priv-app/LibreHU-FM/LibreHU-FM.apk
adb push install/privapp-permissions-org.librehu.fm.xml /system/etc/permissions/
adb reboot
```
L'APK vient de la release `latest-<branche>` du dépôt (build *release* signé avec la clé commune des applis LibreHU).
Au premier lancement, accepter la permission micro (`RECORD_AUDIO`, demandée par Android pour toute capture).

Essayé aux États-Unis par Reo Au In (02/11/2026) : région Amériques et RDS américain (RBDS) OK. Le reste (niveau
audio, autres régions) reste à valider sur l'appareil ; la séquence est celle d'AOSP et de l'app Jancar.

### Journal FM
**Réglages → Journal → Exporter le journal** : un fichier texte (`librehu-fm-<date>.log`, enregistré où on veut) avec
l'état de la radio et des réglages, `/dev/fm` (existe, lisible, inscriptible), la bibliothèque native, les lignes FM
et audio du logcat (`LibreHU-FM`, `FMLIB_*`, pilote MediaTek FM / WMT, AudioFlinger / AudioPolicy), les 400
dernières lignes, les messages FM / WMT du noyau (`dmesg`) et les propriétés FM / audio. Avec le root : journal de
tout le système ; sans : Android ne donne à l'appli que ses propres lignes.

### « La puce FM n'a pas démarré (/dev/fm) » avec `FMR_pwr_up error freq: 1000`
Corrigé : installée en appli privilégiée, l'appli charge la `libfmcust.so` de Jancar (`/system/lib64`), qui donne la
bande en pas de 10 kHz (8750 à 10800), alors que la mise sous tension se fait en pas de 100 kHz (1000 = 100 MHz) :
le contrôle de bande refusait toute fréquence avant même d'appeler le pilote. Il compare maintenant dans la même
unité.

### « La puce FM n'a pas démarré (/dev/fm) »
`/dev/fm` s'ouvre mais la mise sous tension (`FM_IOCTL_POWERUP`) est refusée par le pilote. L'appli réessaie une fois
après avoir refermé et rouvert `/dev/fm` (la fonction FM de la puce combo, WMT, peut ne pas être prête). Si l'erreur
reste, le journal du pilote dit pourquoi :
```
adb shell su -c "dmesg | grep -i -E 'fm|wmt'" > fm_dmesg.txt
adb logcat -d -s LibreHU-FM FMLIB_COM FMLIB_CORE FMLIB_JNI FMLIB_ERR > fm_logcat.txt
```

## Root (SuperSU) : demandé une fois pour toutes

Cette appli a besoin du root par SuperSU (installé dans la ROM) ; chaque demande doit être accordée avec « Se
souvenir ». Pour que toutes les fenêtres SuperSU arrivent au même moment, l'assistant de premier démarrage de LibreHU
Launcher (« Autoriser le root pour toutes les applis LibreHU ») interroge chaque appli LibreHU l'une après l'autre :
`RootRequestReceiver`, sur `org.librehu.action.REQUEST_ROOT` envoyé à ce paquet, lance une fois `id` par `su` (SuperSU
affiche alors la demande de cette appli), puis répond `org.librehu.action.ROOT_RESULT` (extras `package`, `granted`)
au paquet indiqué dans `reply_to`. Rien d'autre que `id` n'est lancé ; une seconde demande dans les 20 s est ignorée. Seule une appli signée avec la clé LibreHU peut l'envoyer (permission de signature `org.librehu.permission.ROOT_REQUEST`).

Toutes les commandes root passent par `Su.kt` : `su -c COMMANDE` pour Magisk, KernelSU, KernelSU Next, APatch et
SuperSU, `su 0 sh -c COMMANDE` pour le vieux `su` d'AOSP de certaines ROM Jancar (`/system/xbin/su` :
`su [UID [COMMANDE…]]`, refuse `-c` avec « invalid uid/gid »), reconnu une fois par `su -v` (les autres y répondent
par leur version, sans demande de root). Avec KernelSU / KernelSU Next, autoriser l'appli dans le gestionnaire (liste
Superuser) : le noyau ne détourne `/system/bin/su` que pour les applis autorisées.

## Appli téléphone (LibreHU Bridge)

Réglable depuis le téléphone par l'appli LibreHU Bridge (Android et iPhone), à travers LibreHU-service : la radio (marche, fréquence, stations, recherche, balayage) et tous les réglages (RDS et RT+, bande et région, chemin audio, radio internet, logos).
Fournisseur `<paquet>.bridge` (`bridge/BridgeProvider.kt`), réservé aux applis signées avec la clé LibreHU (permission
`org.librehu.permission.BRIDGE`, vérifiée dans `call()` lui-même) ; format décrit dans
[LibreHU-service, docs/bridge.md](https://github.com/LibreHU/LibreHU-service/blob/main/docs/bridge.md).

## Langues

Anglais et français, plus 18 langues traduites par IA (Claude), sans relecture par des natifs pour l'instant :
espagnol, italien, portugais (Portugal et Brésil), néerlandais, tchèque, roumain, russe, ukrainien, turc, coréen,
chinois (simplifié et traditionnel), vietnamien, thaï, hindi, indonésien et géorgien. L'appli suit la langue
d'Android. Corrections bienvenues : fichiers `app/src/main/res/values-<langue>/strings.xml`.

## Optimisation (R8)

L'APK publié par la CI (`assembleRelease`) est **optimisé par R8** : code et ressources réduits et optimisés, ce qui
rend Jetpack Compose nettement plus fluide ([Compose performance](https://developer.android.com/develop/ui/compose/performance)),
**sans renommage** (`-dontobfuscate` dans `app/proguard-rules.pro`) : les traces des journaux restent lisibles. Les
règles gardent aussi ce qui n'est appelé que par son nom (méthodes natives, helpers root lancés par `app_process`). Si
une fonction plante avec « class / method not found », regarder `usage.txt` dans l'artefact *R8 reports* de la CI (ce
que R8 a retiré) et ajouter une règle `-keep`.

**Look de la bêta (21/12/2026)** : celui de LibreHU-service, comme toutes les applis LibreHU. Radio (FM, DAB+,
Internet) en plein écran avec un bouton **Menu** ; le menu a la recherche, les sources et une page par rubrique de
réglages (RDS, bande et région, son du tuner, réception, radio internet, logos, titres entendus, journal, infos).
Material 3 Expressive, police Google Sans Flex (SIL OFL 1.1, `third_party/GoogleSansFlex-OFL.txt`), textes de 20 sp au
moins, cibles de 76 dp, une colonne sur téléphone.
La rubrique **DAB+** est dans le menu même sans clé (elle dit quelles clés marchent). Région automatique : un pays
américain tiré de la langue (anglais des États-Unis) ne donne plus la bande Amériques quand le fuseau horaire est
ailleurs (Europe, Asie, Afrique).

**Couleurs** : l'appli suit LibreHU Launcher en direct : clair / sombre et **couleur d'accent**, y compris la couleur
personnalisée. Toutes les teintes de l'écran (fonds, cartes, boutons, textes) sont tirées de cet accent (`ui/AccentScheme.kt`,
couleurs OKLCh à la clarté des tons Material 3), donc le contraste des textes reste d'au moins 4,5:1 quelle que soit la
couleur choisie. Sans launcher, ou s'il ne donne pas d'accent : couleurs du fond d'écran (Android 12 et plus), sinon le bleu
de LibreHU. Les styles du launcher (usine, LHU-Link, rétro, police à segments) ne changent plus que le launcher.

**Son des touches** : chaque toucher (sans glisser ni appui long) fait le petit son choisi dans LibreHU Launcher
(Paramètres → Personnalisation → Son des touches : un son par style parmi 26, ou aucun) ; le launcher le publie
(colonne / extra `click`), un launcher plus ancien donne le son par défaut de son style. Sons de LibreHU (synthétisés),
de **Kenney** ([kenney.nl](https://kenney.nl/assets/interface-sounds), CC0, version WAV de **Hugo Locurcio (Calinou)** :
[Calinou/kenney-interface-sounds](https://github.com/Calinou/kenney-interface-sounds)) et de l'**Android Open Source
Project** (sons tactiles, Apache 2.0) : détail et licences dans `third_party/KEYCLICK-SOUNDS.md`
(`res/raw/click_*.wav`, `ui/KeyClick.kt`).

**Widgets** : clair / sombre et couleur d'accent du launcher, comme l'écran.

## Licence

Copyright (C) 2026 les contributeurs de LibreHU.

Le code de ce dépôt est sous **GNU AGPL v3 ou ultérieure** (`AGPL-3.0-or-later`, fichier [`LICENSE`](LICENSE)), avec les
[termes additionnels](LICENSE-ADDITIONAL-TERMS.md) de son article 7 : garder la mention « Basé sur LibreHU –
https://github.com/LibreHU » et marquer une version modifiée comme telle. Qui distribue une version modifiée, ou la
fait utiliser à distance, doit en donner le code source complet sous la même licence.
Les correctifs RDS de Reo Au In sont publiés sous la même licence, avec son accord (06/11/2026).

L'appli affiche ces mentions dans la rubrique **Infos** du menu : version, « Basé sur LibreHU », licence et termes additionnels, adresse du code source, contact, projets repris et texte de leurs licences.

Code, API, données, bibliothèques, polices et sons d'autres projets : section [Crédits](#crédits)
ci-dessous ; ils gardent leur licence.

## Crédits

**Code repris** (licences dans les fichiers, `dab/` et `third_party/`) :

- [DABplay+](https://github.com/jvspier/dabplayplus) de **jvspier** (MIT) : tout le moteur DAB+ (`dab/`, voir
  [dab/README.md](dab/README.md)) et la base de la clé USB et du focus audio
  (`app/src/main/java/org/librehu/fm/dab/DabRadio.kt`).
- [rtl-sdr](https://github.com/rtlsdrblog/rtl-sdr-blog) de **Steve Markgraf, Dimitri Stolnikov**, Osmocom et
  **RTL-SDR Blog** (GPL-2.0-or-later) et [libusb](https://github.com/libusb/libusb) (LGPL-2.1-or-later) : accès aux clés
  RTL-SDR, `dab/driver-rtlsdr/src/main/cpp/third_party/` ([README](dab/driver-rtlsdr/src/main/cpp/third_party/README.md)).
- [nrsc5](https://github.com/theori-io/nrsc5) d'**Andrew Wesie, Clayton Smith** et Theori (GPL-3.0-or-later) et
  [FAAD2](https://github.com/knik0/faad2) (GPL-2.0-or-later ; « Code from FAAD2 is copyright (c) Nero AG,
  www.nero.com ») : décodage HD Radio, même dossier.
- **JNI FM d'AOSP** (The Android Open Source Project, Apache 2.0), version
  [LineageOS FMRadio](https://github.com/LineageOS/android_packages_apps_FMRadio/tree/lineage-16.0/jni/fmr) :
  `app/src/main/cpp/fmr/` ([README](app/src/main/cpp/fmr/README.md)), avis dans `third_party/AOSP-NOTICE.txt`.
- [redsea](https://github.com/windytan/redsea) d'**Oona Räisänen** (MIT, `third_party/redsea-LICENSE.txt`) : table de
  caractères RDS, décodage eRT / eRT+ et indicatifs RBDS (`RdsText.kt`, `Ert.kt`, `Rbds.kt`).

**API et données** :

- [Radio Browser](https://www.radio-browser.info) (base communautaire, serveur
  [radiobrowser-api-rust](https://github.com/segler-alex/radiobrowser-api-rust) de **segler-alex**, API
  `all.api.radio-browser.info`, [documentation](https://docs.radio-browser.info/)) : logos des stations FM, catalogue
  de la radio internet, compteur d'écoutes ; l'appli envoie son User-Agent comme la documentation le demande.
- Normes : RDS (EN 50067 / IEC 62106), RBDS (NRSC-4-B), DAB (ETSI EN 300 401) et DAB+ (ETSI TS 102 563), ces deux
  dernières dans le moteur DABplay+.
- Pilote `/dev/fm` de MediaTek (ioctl du noyau) ; structure d'accord de l'AC8257 relevée dans la `libfmjni.so` de
  Jancar (interopérabilité).
- [LibreHU-service](https://github.com/LibreHU/LibreHU-service) (API `setRadioAntenna`) et Jancar ivi-services
  (`IRadio`) pour l'alimentation de l'antenne.

**Bibliothèques** (Apache 2.0) : AndroidX Media3 / ExoPlayer, Jetpack Compose et Material Icons, AndroidX Core /
Activity / Lifecycle, kotlinx.coroutines. Tests : JUnit 4 (EPL 1.0), org.json (domaine public).

**Police et sons** (`third_party/`) : Google Sans Flex (Google, SIL OFL 1.1) ; sons des touches de **Kenney** (CC0, version WAV de **Hugo Locurcio / Calinou**) et
d'AOSP (Apache 2.0).

**Guides** : taille tactile minimale en voiture de Google
([Design for Driving, Sizing](https://developers.google.com/cars/design/android-auto/design-system/sizing)).

**Essais** : **Reo Au In** (FM et RBDS aux États-Unis ; réception FM meilleure avec l'ampli d'antenne coupé).

## Soutenir le projet

LibreHU est développé bénévolement, sur le temps libre, et toutes ses applis restent gratuites. Si le projet vous est
utile, vous pouvez le soutenir par un don sur [Liberapay](https://liberapay.com/DokT/donate) (association française à
but non lucratif, dons récurrents) :

[![Faire un don avec Liberapay](https://liberapay.com/assets/widgets/donate.svg)](https://liberapay.com/DokT/donate)
[![Donateurs sur Liberapay](https://img.shields.io/liberapay/patrons/DokT.svg?logo=liberapay)](https://liberapay.com/DokT/)

## Contact

[librehu@proton.me](mailto:librehu@proton.me)
