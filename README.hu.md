# Droid Dialogue Satellite

[English version](README.md)

> A gombok, menüpontok és beállítások neveit angolul írom (félkövérrel vagy dőlten), ahogy az alkalmazásban és a
> Home Assistant angol felületén szerepelnek. Ha a Home Assistantod magyarul van, a megfelelő magyar nevet keresd.

Home Assistant hangsatellite **régi Android telefonokhoz (Android 4.0 és újabb, API 14)**.
A Home Assistant úgy látja a telefont, mint bármilyen más hangsatellitet: az ébresztőszó után továbbítja a hangodat,
és lejátssza a kimondott választ. Kétféleképpen csatlakoztathatod, az alkalmazásban kell kiválasztani:

- **ESPHome API (alapértelmezett, ajánlott).** A telefon egy ESPHome hangeszköznek adja ki magát. A Home Assistant az
  ESPHome integrációval adja hozzá, és **egyetlen eszközt** kap, amelyben van egy Assist satellite és egy
  médialejátszó (hangszóró), a hangszóró állapotát pedig a telefon küldi, nem kell lekérdezgetni.
- **Wyoming, külön DLNA hangszóróval.** A régebbi mód: egy Wyoming satellite és egy DLNA médiarenderelő.
  Lásd: [Wyoming és DLNA](#wyoming-és-dlna).

Hogy hol hallja meg a rendszer az ébresztőszót, az a második választás, az ESPHome kapcsolatnál:

- **Ezen a telefonon** (alapértelmezett): sima Java kód ismeri fel, a saját hangodból készült néhány felvétel alapján.
  Csak az ébresztőszó utáni beszéd hagyja el a telefont.
- **A Home Assistantban (openWakeWord)**: a telefon folyamatosan küldi a mikrofon hangját, és a Home Assistant
  openWakeWord szolgáltatása végzi a felismerést a betanított modelljeivel. Megbízhatóbb, de a mikrofon végig streamel.

> **Állapot: asztali JVM-en és csonkok (stubok) ellen megírva és tesztelve, valódi telefonon még nem futott.**
> A protokollkódot egy hamis Home Assistant kliens ellen teszteltem végpontól végpontig, loopbacken keresztül, az
> ébresztőszó-felismerőt szintetikus beszéddel, a DLNA hangszórót pedig egy hamis UPnP vezérlőpont ellen.
> **Semmi sem találkozott még valódi Home Assistanttal, valódi telefonnal vagy valódi ESPHome integrációval.**
> Lásd: [Mi nincs ellenőrizve](#mi-nincs-ellenőrizve). Kérlek, jelezd, mi történik nálad.

## Mi ez nem

- A telefonon futó ébresztőszó-felismerő egy **személyes sablonillesztő** (MFCC jellemzők és dinamikus időillesztés,
  DTW), nem neurális modell, mint az openWakeWord. Csak azt a kifejezést ismeri, amelyet *te* mondtál fel,
  *a te hangodon*, és észrevehetően kevésbé megbízható, mint az openWakeWord, főleg zajban vagy egy nagy szoba
  túlsó végéből. Erre való az *In Home Assistant* választás.
- Nincs visszhangcsökkentés. A felismerő szünetel, amíg válasz szól, de a beszédfelismerő így is felveheti a telefon
  saját hangszóróját, ha nagyon felhangosítod.
- **Nem ESP32, és nem egy flashelhető ESPHome eszköz.** Az ESPHome natív API-nak csak azt a részét beszéli, amelyre egy
  médialejátszós hangsatellitnek szüksége van. Nem adhatsz neki YAML fájlt vagy OTA frissítést, és nem támogatja az
  API titkosítási kulcsát vagy jelszavát (lásd: [Biztonság](#biztonság)).
- Nem indítópult-szerű, mindig futó alkalmazás: előtér-szolgáltatásként fut értesítéssel, és CPU- és Wi-Fi wake lockot
  tart, ezért a telefon maradjon töltőn.

## Telepítés

Töltsd le az APK-t a legfrissebb kiadásból (vagy egy build futás artifactjai közül), aztán:

```
adb install -r droid-dialogue-satellite-*.apk
```

vagy másold át a telefonra, és nyisd meg (előtte engedélyezd a beállításokban az "Unknown sources" opciót).

## Beállítás (ESPHome API)

1. Nyisd meg az alkalmazást, és koppints a **Start** gombra. Ha kéri (Android 6 és újabb), engedélyezd a mikrofon
   használatát. Az állapotsor megmutatja a telefon címét és a portot (6053).
2. A Home Assistantban nyisd meg a **Settings, Devices & services** menüt. A telefonnak fel kell tűnnie egy
   felfedezett **ESPHome** eszközként "Droid Dialogue <modell>" néven, koppints az **Add** gombra. Ha nem jelenik meg
   (sok router eldobja a multicast csomagokat a Wi-Fi kliensek között), válaszd az **Add integration, ESPHome**
   lehetőséget, és add meg a telefon címét és portját. **A titkosítási kulcsot hagyd üresen.**
3. A Home Assistant létrehoz egy eszközt egy **assist satellite** és egy **media player** entitással. Válaszd ki hozzá
   az Assist pipeline-t (Settings, Voice assistants).
4. Ébresztőszó **ezen a telefonon**: koppints a **Record sample** gombra, és három másodpercen belül mondd ki a
   kifejezésedet. Ezt csináld meg legalább **háromszor**, mindig ugyanúgy, abban a szobában, ahol a telefon állni fog.
   Aztán mondd ki a kifejezést. Az állapotsor **élő pontszámot** (live score) mutat, és ennek a **küszöbérték**
   (threshold) alá kell csökkennie ahhoz, hogy felismerje. Ha a valódi próbálkozások kimaradnak, növeld az
   érzékenységet (vagy vegyél fel több mintát). Ha magától kioldódik, csökkentsd az érzékenységet, vagy vegyél fel
   tisztább mintákat.
5. Ébresztőszó **a Home Assistantban**: a **Start** előtt válaszd ezt a lehetőséget az alkalmazásban, telepítsd az
   openWakeWordöt a Home Assistantban (add-onként vagy konténerként, Wyoming eszközként hozzáadva), és válaszd ki az
   Assist pipeline-ban az openWakeWordöt és egy ébresztőszót. A telefon ezután folyamatosan streameli a mikrofont, a
   felvételi vezérlők ki vannak kapcsolva. A kettő között a Home Assistantban a **Wake word engine** választóval is
   válthatsz.

A **Talk now** ébresztőszó nélkül indít egy kérést, ami jól jön, ha először a Home Assistant oldalát akarod
ellenőrizni. A válasz hangereje a média hangerőgombokat követi. A **Microphone gain** a halk mikrofonú telefonokon
segít. A kapcsolat típusa a következő **Start** koppintásnál lép életbe; az ébresztőszó helye azonnal vált.

### Mit kapsz a Home Assistantban

- Az **assist satellite**: `assist_satellite.announce` (adj meg neki `message` vagy `media_id` értéket) és
  `assist_satellite.start_conversation`, meg a szokásos "beszélj a pipeline-nal" folyamat. A követő kérdések
  folytatják a beszélgetést, ha a pipeline ezt kéri.
- A **media player**: lejátszás, szünet, leállítás, hangerő és némítás, az állapotot a telefon küldi a Home
  Assistantnak, a `media_player.play_media` és a `tts.speak` is célozhatja, és a lejátszó **Browse media** gombja is
  működik (azt játssza le, amit a Home Assistant médiaforrásai közül, például a helyi médiából kiválasztasz). A kimondott válaszokat és a
  bejelentéseket a Home Assistant által megadott URL-ről játssza le, ezért ugyanazok érvényesek, mint a DLNA-nál: a
  telefonnak meg kell tudnia nyitni azt a címet (állítsd a Home Assistant **Internal URL** értékét sima `http://`
  címre, IP-címmel, mert a régi Android nem tud `.local` neveket feloldani, és modern TLS-t sem használ), és azt
  játssza le, amit az Android saját lejátszója dekódolni tud (MP3, WAV, AAC, Ogg, FLAC Android 3.1-től).
- A telefon **naplója** az ESPHome eszköz napló nézetében.
- A **beállítások és az ébresztőszó-minták** gombokként, csúszkákként és szenzorokként (a következő rész).
- Amíg bármi szól, a telefonon futó ébresztőszó ki van kapcsolva, így a telefon nem hallgatja saját magát.

### Beállítások és minták a Home Assistantból

Az eszköz oldala a Home Assistantban azt is tartalmazza, ami az alkalmazás beállítóképernyőjén van, így a telefon
megérintése nélkül is felvehetsz és törölhetsz ébresztőszó-mintákat:

- **Gombok:** **Record sample**, **Clear samples**, **Remove last sample** és **Talk now**.
- **Beállítások:** **Wake word detection** (kapcsoló), **Sensitivity** (csúszka, 0-tól 100-ig), **Microphone gain**
  (csúszka, 1-től 10-szeresig), **Wake phrase** (szöveg) és **Wake word engine** (választó: *On this phone* vagy
  *Home Assistant (openWakeWord)*, azonnal vált, újraindítás nélkül).
- **Diagnosztika:** **Samples**, **Match threshold**, **Live match score** (alapból le van tiltva, mert folyamatosan
  változik; legfeljebb másodpercenként kétszer frissül, ezért hangoláskor kapcsold be), **Detections**, valamint a
  szöveges **Recording status**, **Last detection** és **Microphone**.

Minta felvételéhez a Home Assistantból nyomd meg a **Record sample** gombot. A felvétel három másodperc múlva
indul, hogy legyen időd odamenni a telefonhoz és felkészülni, és három másodpercig tart: mondd ki a kifejezést a
telefon közelében. A **Recording status** végigköveti a lépéseket ("Recording starts in 3 seconds", "Recording for
3 seconds. Say the phrase now", "Sample 2 saved. Record 1 more"). Legalább három minta kell, ezért ismételd meg.
Ha egy elromlott, a **Remove last sample** törli. Amit itt átállítasz, azonnal elmentődik a telefonon, és megjelenik
a telefon képernyőjén, és fordítva is.

### Biztonság

Az API titkosítás és jelszó nélkül fut, mint egy olyan ESPHome eszköz, amelyen egyik sincs beállítva, és a Wyoming
kapcsolat is így működik. A hálózatodon bárki csatlakozhat a porthoz. Ezután feliratkozhat hangasszisztensként,
megkaphatja a telefon által streamelt hangot, lejátszathat a telefonnal egy streamet, és átállíthat minden beállítást
vagy törölheti a mintákat. Az **In Home Assistant**
ébresztő módban a telefon folyamatosan streamel, ezért az az érzékenyebb beállítás. Csak olyan hálózaton használd,
amelyben megbízol, és ne tedd elérhetővé a portot az internet felől.

## Wyoming és DLNA

A régebbi kapcsolat használatához válaszd az alkalmazásban a **Wyoming** lehetőséget. Ekkor a telefon egy Wyoming
satellite a 10700-as porton (Home Assistant: **Add integration, Wyoming Protocol**, vagy Android 4.1-től automatikusan
felfedezve), és az ébresztőszót mindig a telefon ismeri fel.

Ebben a módban kétféleképpen szólaltathatja meg a Home Assistant a telefont. Mindkettő egyszerre működik.

**1. Bejelentések (Wyoming).** A telefon egy Assist satellite, ezért a Home Assistant felkínálja hozzá az
`assist_satellite.announce` műveletet: adj meg neki `message` értéket (a pipeline hangján mondja ki) vagy `media_id`
értéket. A Home Assistant a Wyoming satellitet nem alakítja `media_player`ré, ezért a `tts.speak` és a
`media_player.play_media` így nem célozhatja.

**2. Médialejátszó (DLNA).** Ehhez a telefon DLNA / UPnP médiarenderelőként is bejelentkezik. A Home Assistantban nyisd
meg a **Settings, Devices & services** menüt. A *DLNA Digital Media Renderer* integráció magától megtalálja az
eszközöket, és a telefont **Discovered** (felfedezett) állapotban mutatja, "Droid Dialogue <modell> Speaker" néven. Ha
nem jelenik meg, használd az **Add integration, DLNA Digital Media Renderer** lehetőséget, és ha az eszköz címét kéri,
add meg azt, amit az alkalmazás a *Speaker* sorban mutat, például `http://192.168.1.50:49152/description.xml`. Ezután
kapsz egy `media_player`t lejátszással, szünettel, leállítással, hangerővel és némítással, és a
`media_player.play_media` és a `tts.speak` műveletek célozhatják.

Tudnivalók:

- A Home Assistant saját dokumentációja arra figyelmeztet, hogy a TTS művelet egyes DLNA eszközökkel "might not work"
  (előfordulhat, hogy nem működik). Ezzel az eszközzel úgy készült, hogy működjön, de valódi Home Assistanttal nem
  próbáltam ki.
- A lejátszó állapotát a Home Assistant **lekérdezi** (polling), ezért pár másodpercet késhet. (A telefon szándékosan
  elutasítja az eseményfeliratkozásokat; a Home Assistant ilyenkor visszavált lekérdezésre.)
- Csak `http://` és `https://` címeket fogad el, és a fenti Internal URL megjegyzések itt is érvényesek.
- A hálózatodon bárki lejátszathat egy streamet egy DLNA hangszóróval, a szabványban nincs jelszó. Ha ez zavar,
  vedd ki a pipát az *Also be a speaker* mellől. A következő Start koppintásnál lép életbe.

## Mi nincs ellenőrizve

Ezekkel legyél tisztában, mielőtt rááldozol egy estét:

- **Valódi Home Assistant.** Az ESPHome API-ra vonatkozó minden a publikált protokoll és az ESPHome forráskódja
  alapján készült, és egy olyan hamis Home Assistant ellen teszteltem, amelyet ugyanabból a megértésből írtam.
  Ha valamit félreértettem, mindkét oldal ugyanazt a hibát tartalmazza. Az üzenet- és mezőszámokat egy friss ESPHome
  kiadás generált kódjával vetettem össze, nem magával a `.proto` fájllal.
- **Felfedezés.** A Home Assistant csak akkor ajánl fel automatikusan egy ESPHome eszközt, ha megtalálja a megfelelő
  multicast DNS rekordot. Az alkalmazás ezekre maga válaszol (az Android 4 nem tudja őket a rendszeren keresztül
  közzétenni), az UDP 5353-as porton hallgatva a rendszer saját szolgáltatása mellett. Hogy ez Android 4.4-en
  működik-e, nem próbáltam ki. Ha az állapotsor szerint a felfedezés ki van kapcsolva, add hozzá a telefont cím
  alapján; ez mindig működik, ha a port elérhető.
- **Hogyan választ a Home Assistant ébresztőszót egy ESPHome satellitehez** az *In Home Assistant* módban. A telefon
  úgy küldi a kérést, ahogy az ESPHome eszközök, és a Home Assistantnak a pipeline ébresztőszavát kell használnia;
  ha a te verziód máshol kéri az ébresztőszót, ez a mód még nem fog működni. A telefonos mód ettől nem függ.
- **A beállítás- és mintaentitások.** A gombok, a kapcsoló, a csúszkák, a választó, a szöveg és a szenzorok üzeneteit
  ugyanazzal a hamis Home Assistanttal teszteltem, de azt, hogy egy valódi Home Assistant hogyan jeleníti meg őket
  (nevek, csoportosítás, a letiltott élő pontszám), nem láttam, és a gombbal indított felvételt sem valódi
  telefonon. Az alkalmazás mikrofonos része (`MicCapture`, amely a mintákat birtokolja) csak Androidon fut, és nincs
  asztali tesztje: csonkok ellen lefordítottam, de nem futtattam.
- **Egyéb helyek.** Valódi telefon, a mindig streamelő mód CPU- és akkumulátorhasználata egy gyenge telefonon, a
  valódi Android build (az SDK `d8` és `aapt2` lépései csak a GitHub Actionsben vagy a `build-in-workspace.sh`-ban
  futnak, ott nem, ahol ez íródott), és a Xperia E1-en kívüli régi telefonok.
- **Nincs megépítve:** a telefonon futó ébresztőszó-modellek (microWakeWord). A választás a telefonon lévő személyes
  sablonok, vagy az openWakeWord a Home Assistantban.

## Építsd meg magad

A GitHubra pusholva automatikusan megépül (`.github/workflows/build.yml`): lefutnak a tesztek, aztán elkészül az APK, és
csatolódik a futáshoz. Kiadás közzétételéhez pusholj egy `v1.0.0`-hoz hasonló taget.

Egy friss Linux munkaterületen (Codespaces, dev container, felhős VM) egyetlen parancs telepíti a JDK-t és a szükséges
Android SDK darabokat, lefuttatja a teszteket, és megépíti az APK-t:

```
bash build-in-workspace.sh
```

(A `SETUP_ONLY=1` csak az eszközöket telepíti, a `SKIP_TESTS=1` kihagyja a teszteket.) A JDK-hoz `apt-get`et használ,
az Android parancssori eszközöket pedig a Google-től tölti le, ezért internetelérés kell hozzá.

Vagy csináld kézzel. Kell hozzá JDK 17+, az Android SDK (`ANDROID_HOME`) egy platformmal és build-toolsszal, és a `zip`:

```
./test.sh     # asztali tesztek, nem kell hozzá Android
./build.sh    # build/droid-dialogue-satellite-<version>.apk
```

A build közvetlenül az SDK parancssori eszközeit használja (javac, d8, aapt2, zipalign, apksigner) `--min-api 14`
értékkel, és az Android keretrendszeren kívül nincs más függősége. Alapértelmezetten a debug kulccsal ír alá. Saját
kulcshoz állítsd be a `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` (és `KEY_PASSWORD`) változókat; a GitHub
Actionsben az `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`
secreteket. Az Android csak akkor frissít egy alkalmazást helyben, ha ugyanazzal a kulccsal van aláírva.

## Hogyan működik

- `esphome/`: az ESPHome natív API (titkosítatlan). A Home Assistant a telefonhoz csatlakozik a 6053-as porton, és a
  protokoll kézzel van megírva (a `Pb` olvassa és írja a protobufot, a `Frames` a keretezést, a `Msg` az üzeneteket).
  Az `ApiServer` fogadja a kapcsolatokat, az `EsphomeSatellite` pedig az állapotgép: válaszol a `hello` és a
  `device info` üzenetekre, felsorolja a médialejátszót, küldi az állapotát, és futtatja a hangfolyamatot. Az
  ébresztőszó után `voice assistant request` üzenetet küld, hangüzenetekként streameli a mikrofont, követi a pipeline
  eseményeit, és lejátssza a válasz URL-jét a `tts end` eseményből. A `Mdns` válaszol az `_esphomelib._tcp`
  lekérdezésekre, hogy a Home Assistant felfedezhesse a telefont. Ha az ébresztőszót a Home Assistant ismeri fel, a
  telefon ébresztőszó-jelzővel indít egy kérést, folyamatosan streameli a mikrofont, és minden futás után újra
  felkészül. A `DeviceControls` az a felület, amelyen az alkalmazás megmutatja a beállításait és a mintáit a
  satellitenek, amely entitásokká alakítja őket (az `app/` mappában az `AppControls` valósítja meg); minden
  értékváltozásnál új állapotot küld, akár a telefonon, akár a Home Assistantban változott.
- `core/`: a Wyoming protokoll és a Wyoming satellite állapotgépe. A Home Assistant a telefonhoz csatlakozik.
  Küld egy `describe` üzenetet, a telefon `info`-val válaszol (egy "Droid Dialogue <modell>" nevű satellite), és a
  Home Assistant `ping` és `pong` üzenetekkel tartja életben a kapcsolatot. Az ébresztőszónál a telefon `detection`,
  `run-pipeline` (a beszédfelismeréstől a beszédkimenetig), `audio-start` és 16 kHz-es, mono, 16 bites
  `audio-chunk` üzeneteket küld. Amikor a Home Assistant `transcript` üzenetet küld, a telefon abbahagyja a
  streamelést; a válasz `audio-start`, `audio-chunk` és `audio-stop` üzenetekként érkezik, és a telefon `played`
  üzenettel felel, miután befejezte a beszédet.
- `wake/`: a 10 ms-onként érkező 25 ms-os keretekből 12 MFCC lesz; egy streaming DTW illesztő összeveti őket a
  felvett sablonjaiddal, és akkor jelez, ha az illeszkedés elég közeli, és az illesztett szakasz elég nagy része
  beszéd volt. A küszöbérték abból adódik, mennyire különböznek egymástól a saját mintáid, és az érzékenység
  csúszkával skálázódik.
- `dlna/`: az UPnP médiarenderelő. SSDP felfedezés az UDP 1900-as porton, egy apró HTTP szerver az eszközleíráshoz és
  a SOAP vezérlőhívásokhoz (AVTransport, RenderingControl, ConnectionManager), mindez könyvtár nélkül megírva.
  Csak egy `MediaBackend`-del beszél; az alkalmazás az `android.media.MediaPlayer`-t dugja be.
- `app/`: az előtér-szolgáltatás (ez indítja el a két kapcsolattípus egyikét), a mikrofonfelvétel (`AudioRecord`), a
  válasz lejátszása (`AudioTrack`) és egy kódban felépített kis felület. Minden, ami újabb az API 14-nél, SDK
  verzióellenőrzés mögött van. Néhány régi telefon nem tud 16 kHz-en rögzíteni; ilyenkor az alkalmazás 48, 44,1, 32
  vagy 22,05 kHz-re vált, és maga alakítja át 16 kHz-re (az állapotsor mutatja, melyik mintavétel van használatban).

A hang csak az ébresztőszó (vagy a **Talk now**) után hagyja el a telefont, csak a csatlakoztatott Home Assistanthoz
jut el, és megszűnik, amikor a Home Assistant megkapta az átiratot.

## Hibaelhárítás

- *A telefont nem találja meg ESPHome eszközként:* add hozzá cím alapján (**Add integration, ESPHome**). Ha az
  állapotsor szerint a felfedezés ki van kapcsolva, lehet, hogy egy másik alkalmazás vagy a rendszer foglalja az UDP
  5353-as portot.
- *A Home Assistant titkosítási kulcsot kér, vagy a hozzáadás után rögtön nem tud csatlakozni:* a telefon nem támogatja
  a titkosítást. Hagyd üresen a kulcsot; ha az eszközt kulccsal adtad hozzá, töröld, és add hozzá újra.
- *A Home Assistant módban az ébresztőszó sosem működik:* az állapotsorban egy *Problem* sor jelenik meg, ha a Home
  Assistant jelzi, hogy nincs ébresztőszó-motorja. Telepítsd az openWakeWordöt, és válaszd ki a pipeline-ban.
- *A Record sample a Home Assistantból nem csinál semmit:* a satellitenek futnia kell. Nézd a **Recording status**
  értékét, és a **Microphone** értékét, ha sosem jut túl a "Recording starts in 3 seconds" üzeneten.
- *A Home Assistant nem tud csatlakozni:* ellenőrizd a címet és a portot, és hogy mindkettő ugyanazon a hálózaton van-e;
  néhány router elszigeteli egymástól a Wi-Fi klienseket.
- *A mikrofon nem érhető el:* egy másik alkalmazás használja a mikrofont, vagy az engedélyt megtagadták.
- *Az ébresztőszó után nem hall semmit:* próbáld ki a **Talk now** gombot; ha ez működik, az ébresztőszóhoz több minta
  vagy más érzékenység kell, ha nem, nézd meg az állapotsorban a pipeline és a last event sorokat.
- *A hangszórót nem kínálja fel a Home Assistant (csak Wyoming kapcsolatnál):* add hozzá az integrációt kézzel (lásd:
  *Wyoming és DLNA*). Sok router eldobja a multicast csomagokat a Wi-Fi kliensek között, ez a felfedezést töri el, de
  magát a hangszórót nem. Ha az állapotsor szerint a felfedezés nem elérhető, lehet, hogy egy másik alkalmazás
  használja az SSDP portot.
- *A `tts.speak` vagy a `play_media` néma:* ellenőrizd, hogy a Home Assistant Internal URL értéke sima `http://` cím,
  IP-címmel (nem `.local` névvel), amelyet a telefon meg tud nyitni, és hogy a telefon média hangereje nem nulla.
  Az Android napló (`adb logcat -s DroidDialogue`) megmutatja, mit kapott a hangszóró.
- *Android 14 és újabb:* a mikrofon engedélyét a **Start** előtt meg kell adni.
