# Piano di Screenlate Offline

Aggiornato il 28/12/2026. Ogni passo è una pull request, o più d'una dove indicato. Si passa al successivo solo dopo il
merge e la prova sul telefono.

| Passo | Cosa | Stato |
|---|---|---|
| 0 | Fork, compilazione firmata, controllo privacy | fatto |
| 1 | Prova sul telefono dell'app ancora com'è | in corso: provate le immagini generate, vedi sotto cosa resta |
| 2 | Togliere ML Kit, servizi online e `INTERNET` | fatto, traffico misurato: 0 byte |
| 2e | Aggiornamenti da un archivio F-Droid nostro | scritto, da pubblicare e provare sul telefono |
| 3 | Schermata "frase intera" | da fare |
| 4 | Traduzione della frase sul telefono | da fare |

## Cosa vuole l'utente

Leggere manhua, giochi, sottotitoli impressi nei video e foto come fa Dokuen per il giapponese: punta la parola e vede
pinyin e significato. In più vuole **capire la frase intera**: il pinyin di tutte le parole insieme, il significato di
ognuna, il senso complessivo e le espressioni idiomatiche, che tradotte alla lettera non dicono molto.

Requisiti obbligatori: licenza libera, nessun tracker o account, testo e schermate elaborati solo sul telefono, nessuna
dipendenza proprietaria.

## Misure di partenza (Screenlate 1.2.0, PaddleOCR v6, Android 11 arm64)

Servono da riferimento: dopo ogni passo il riconoscimento non deve peggiorare.

| Prova | Caratteri giusti |
|---|---|
| 8 immagini generate: orizzontale, sottotitoli, gioco, corsivo, piccolo, verticale semplificato e tradizionale | 265 su 265 |
| 6 schermate vere di video con sottotitoli impressi | 61 su 61 |
| Verticale con colonne distanti quanto i caratteri | 0 su 22 |

Tempi: prima parola in 1-1,5 secondi, schermo intero in 1-5 secondi. Memoria: circa 350 MB. Manhua e giochi veri non sono
ancora stati provati.

Con la modalità offline attiva e solo riconoscimento sul dispositivo, in due prove l'app ha comunque inviato 8 KB e 1 KB,
di origine non accertata. L'APK conteneva l'indirizzo della telemetria di Google, tolto con ML Kit nel passo 2a.

Una seconda causa si è vista dopo: all'avvio di una WebView, **Google Play Services apre una connessione che Android conta
come traffico di Screenlate**. Togliere `INTERNET` da solo potrebbe quindi non bastare: il permesso ferma le connessioni
dell'app, ma qui a collegarsi è Play Services, su richiesta di una libreria. Perciò il manifest spegne Safe Browsing e le
statistiche di WebView e toglie l'avvio automatico di EmojiCompat, che chiede un font a Play Services;
`fork/check_privacy.py` fallisce se una di queste impostazioni sparisce. Misurato sul telefono dopo il passo 2d-2: basta,
vedi sotto.

Una terza osservazione: dopo una reinstallazione, con il servizio di accessibilità spento, Android ha contato circa 230 KB
ricevuti. Causa non accertata. Quella compatibile con i numeri: il catalogo dei dizionari (circa 104 KB compressi) veniva
riscaricato da ogni schermata che lo mostrava, e dopo una reinstallazione la modalità offline era spenta.

**Dopo il passo 2d-2 (28/12/2026):** Android conta **0 byte** a nome dell'app, sia dopo un aggiornamento sia dopo
un'installazione da zero. È il valore da ritrovare dopo ogni passo.

## Passo 1: l'app com'è

Installare l'APK del passo 0 accanto a Screenlate e verificare che si comporti come l'originale. Nessuna modifica al
codice. Serve a distinguere, dopo, i difetti nostri da quelli già presenti: `main` ha centinaia di commit in più della
1.2.0 provata finora.

Provato con le immagini generate. **Restano da provare:** video veri, manhua, giochi, Anki e fotocamera.

## Passo 2: niente rete e niente componenti proprietari

Diviso in più pull request, in quest'ordine. Ognuna accorcia `known` in `privacy-rules.json`, tranne quella sul popup cinese
e la 2d-1.

**2a. ML Kit (fatto).** Motore e dipendenze tolti. Senza una scelta dell'utente una lingua legge con il modello
consigliato dal catalogo, poi con PaddleOCR, poi con il primo installato (`defaultModelRank` in `OcrModelChoices.kt`). Il
nome `ML_KIT` resta solo per aprire le foto già salvate (`MlKitPhotosTest`): non toglierlo da `OcrEngineType`. Fino al
passo 2d-1 nessun modello era incluso: andava scaricato dalla schermata della lingua o dalle impostazioni di riconoscimento.

**2b. Riconoscimento nel cloud (fatto).** Tolti Google Lens, le scelte "Entrambi" e "Cloud" e le impostazioni che
servivano solo al cloud (potenziamento OCR, riduzione del carico). `CompositeOcr` legge prima la fascia attorno al
puntatore, poi tutto lo schermo. Le scelte salvate, anche nei vecchi backup, non si leggono più: chi usava solo il cloud
deve scaricare un modello. I nomi `LENS`, `BOTH` e `CLOUD` restano solo per aprire le foto già salvate (`LensPhotosTest`):
non toglierli da `OcrEngineType` e `OcrEngines`.

**2c. Traduttori online e AI (fatto).** Tolti i moduli `core/translate` e `core/ai`, le loro schermate e il passaggio del
testo alle app di traduzione o AI. Resta l'interfaccia `SentenceTranslation` (`overlay/.../translate`), che collega il popup
e le note a un traduttore: finché c'è `NoSentenceTranslation` il pulsante non si vede e `{sentence-translation}` lascia il
campo vuoto. I vecchi backup si aprono senza quelle sezioni. `RemovedSettings` cancella all'avvio le impostazioni e le
chiavi API rimaste: il passo 4 non deve riusare quei nomi (`translation_button` e gli altri), altrimenti si cancellano da
soli.

**Popup cinese (fatto).** Tre modifiche richieste dall'utente, solo per il cinese le prime due:

- **Composizione.** Il tocco su un carattere mostra radicale, componenti, tipo e spiegazione, anche senza dizionario dei
  caratteri. I dati vengono da `dictionary.txt` di makemeahanzi (LGPL-3.0 o successiva): la compilazione lo scarica da un
  commit fissato, ne controlla lo SHA-256 e `fork/character_compositions.py` tiene i campi che servono. Indirizzo e
  checksum stanno in `dictionary/api/build.gradle.kts`. Le spiegazioni sono in inglese. Alcuni caratteri hanno
  componenti che i dati non conoscono: la scheda lo dice e non li inventa.
- **Siti.** Un solo pulsante con Dong Chinese, MDBG, Chinese Grammar Wiki e Tatoeba, che si può nascondere. Tolti Google
  Immagini, jpdb, Nadeshiko e Immersion Kit, compresa la ricerca di immagini per le note di Anki. `RemovedSettings`
  cancella all'avvio le loro impostazioni: non riusare quei nomi.
- **Voce del telefono.** `AndroidSpeechOutput` si ricollega se il motore vocale si chiude o non è più quello predefinito, e
  in modalità offline accetta solo voci installate.

Il passo 2d è diviso in due, perché tocca troppo codice per una pull request sola: prima i dati nell'APK, poi via la rete.
Così l'app legge il cinese da sola prima di perdere i download.

**2d-1. Dati nell'APK e modelli da file (fatto).** Non tocca `known`: la rete c'è ancora.

- **Inclusi nell'APK:** CC-CEDICT, CC-CEDICT Hanzi, Wiktionary cinese-inglese e cinese-italiano breve, le frequenze
  `wordfreq` e PaddleOCR v6 con il suo rilevatore, circa 61 MB. Indirizzi e SHA-256 stanno in
  `dictionary/api/src/main/assets/catalog/bundled.json`: per una versione nuova si cambiano insieme lì, e in `NOTICE` la
  versione citata. La compilazione li scarica (`DownloadAssetsTask`) e si ferma se il contenuto non corrisponde.
- `BundledFiles` fa puntare agli asset le voci del catalogo di quei file, anche in un catalogo scaricato.
  `dictionaries-v2.json` resta identico all'originale, per non avere conflitti negli aggiornamenti.
- `BundledDictionaries` ora riguarda il cinese. All'avvio l'app installa prima i modelli, poi i dizionari. Chi ha già un
  dizionario, in qualunque versione, tiene il suo con ordine, stato e impostazioni. Un dizionario eliminato torna solo se lo
  si reinstalla dalla schermata Dizionari.
- **Modelli OCR da file:** dalle impostazioni di riconoscimento (`OcrModelImport`). Vale solo un file con uno SHA-256 del
  catalogo; per gli altri l'app dice perché li rifiuta.

**Backup (fatto).** Su Android 11 i backup con modelli o dizionari si salvavano ma non si ripristinavano: il livello di
compressione cambiava a metà archivio e la prima voce scritta dopo perdeva 512 byte. Ora il livello si imposta una volta
sola, prima della prima voce: non cambiarlo più in là. L'app rilegge ogni backup prima di dire "Backup salvato"
(`BackupCheck.kt`) e ripristina anche quelli già rovinati, senza il modello o il dizionario colpito (`BackupRepair.kt`).

**2d-2. Via la rete (fatto).** `known` è vuoto e l'app non ha più `INTERNET`. Tolti gli aggiornamenti dell'app, l'audio
online, i download di dizionari, modelli, font e raccolte audio, la modalità offline e OkHttp.

- **Permessi:** WorkManager dichiara `ACCESS_NETWORK_STATE`, che il manifest dell'app toglie. `INTERNET` non è tolto allo
  stesso modo: se una libreria lo porta, il controllo deve segnalarla. Nessun lavoro deve chiedere una rete a WorkManager,
  altrimenti senza quel permesso si blocca o va in errore; per questo `NetworkWorks` libera all'avvio i download rimasti in
  coda dalle versioni precedenti, prima che WorkManager apra il suo archivio.
- **Catalogo:** `dictionaries-v2.json` resta identico all'originale e serve per nomi, lingue e SHA-256. Si possono
  installare solo le voci incluse nell'APK (`CatalogEntry.isBundled`); le altre non si mostrano.
- **"Passa alla versione inclusa":** compare quando la copia installata è più vecchia (`olderThanShipped`), e agisce solo
  se l'utente lo preme. Il titolo di CC-CEDICT contiene la data, quindi `RenamedDictionarySettings` sposta anche le
  impostazioni che lo nominano: riquadri chiusi, campi di Anki e CSS.
- **Altre lingue:** restano, e la schermata dice che dizionari e modelli si importano da file.
- **Popup:** la CSP permette solo le risorse dell'app.
- **Impostazioni e file rimasti:** `RemovedSettings` e `RemovedNetworkFiles` li cancellano all'avvio. Non riusare quei nomi.
- **Restano apposta:** `DownloadRouteKind` (colonna di Room e backup), gli indirizzi nel catalogo e le regole di lingua
  delle vecchie sorgenti audio in `core/common`: sono testo, nessun codice li apre.

**Fatto quando:** `known` è vuoto; l'APK non ha `INTERNET`; Android non conta traffico a nome dell'app, nemmeno quello di
Play Services; su un telefono pulito l'app legge il cinese senza scaricare niente; l'importazione di un dizionario da
file funziona; AnkiDroid funziona ancora. Le prime due condizioni le controlla la compilazione, le altre si provano sul
telefono.

## Passo 2e: gli aggiornamenti

L'app non cerca più versioni nuove da sola. Al suo posto il client F-Droid controlla un archivio nostro su GitHub Pages.
Come si pubblica e come si aggiunge al telefono: [`ARCHIVIO-FDROID.md`](ARCHIVIO-FDROID.md).

- **Numero di versione:** codice del tag × 10000 + numero di commit (`ScreenlateVersion`), quindi 102001600 circa, sotto il
  limite di Android fino alla versione 20.99.99. Il nome diventa `1.2.0-offline-1601-30816b7`: numero di commit e commit.
  Una build di `main` supera quella del branch unito solo con un **merge commit**: con squash o rebase no. `version.txt`,
  negli archivi dei sorgenti, contiene versione e numero di commit.
- **Pubblicazione:** `fdroid-repo.yml`, solo a mano e solo da `main`. Prende l'APK già firmato da "Offline APK", ne controlla
  certificato, commit, privacy e numero di versione, poi crea l'indice. La logica e i suoi test sono in
  `fork/fdroid_repo.py`; scheda dell'app, impronta del certificato e versione di fdroidserver sono in `fork/fdroid/`.
- **Chiave dell'indice:** diversa da quella dell'APK, nei segreti `FDROID_*`. La vede solo il job che firma l'indice.
- **Anti-feature:** nessuna. Se un passo futuro ne introduce una, va dichiarata in `fork/fdroid/metadata/`.

**Fatto quando:** un client F-Droid con il nostro archivio propone e installa una build più nuova sopra la precedente,
senza perdere dizionari e impostazioni.

## Passo 3: la frase intera

Dal popup, un pulsante (e una voce nel menu della bolla) apre la frase sotto il puntatore:

1. in alto **la frase completa con il pinyin** sopra ogni carattere, con i colori dei toni se attivi;
2. sotto, **le parole nell'ordine della frase**, ognuna con pinyin e primo significato; un tocco apre la voce completa;
3. **le espressioni idiomatiche come blocco unico**, segnalate, con il loro significato e non la somma delle parole;
4. lo spazio per la traduzione, che arriva con il passo 4 e fino ad allora non si mostra.

Punti di partenza nel codice:

- `PopupNotes.sentenceFurigana` divide già la frase nelle parole più lunghe del dizionario (`parseSentence`) e
  `NoteData.sentenceFurigana` in `note.js` mette già ogni sillaba sul suo carattere. Oggi servono solo ad Anki: vanno
  estratte in un componente comune, senza duplicarle.
- I confini della frase li calcola già `Sentence.extract`; sui sottotitoli spezzati in due righe va unito il paragrafo.
- CC-CEDICT segna le espressioni idiomatiche con `(idiom)` nella definizione, e altre come `(saying)`, `(proverb)` o
  `(expr.)`. Verificarlo sui dati veri prima di contarci.

Da decidere bene, con test su frasi vere:

- La parola più lunga non è sempre la divisione giusta: 研究生命 è 研究 + 生命, non 研究生 + 命. Confrontare più divisioni
  possibili usando le frequenze di `wordfreq`, e lasciare che l'utente veda l'alternativa.
- I caratteri con più letture (行, 长, 得, 了) prendono quella della parola a cui appartengono.
- Punteggiatura, numeri e testo latino restano nella frase ma senza pinyin.
- La frase deve comparire entro circa un secondo sul telefono di prova.

Testi dell'interfaccia: `TranslationsTest` pretende ogni stringa in 27 lingue. Le stringhe del fork stanno in
`res/values/fork.xml` e `res/values-it/fork.xml`: per i soli `fork.xml` bastano inglese e italiano, e il lint per le
traduzioni mancanti è escluso solo in quei file.

**Fatto quando:** le frasi delle schermate di prova mostrano pinyin e parole corretti; almeno dieci espressioni idiomatiche
comuni risultano come blocco unico; la schermata si usa sopra le altre app in verticale e in orizzontale.

## Passo 4: la traduzione sul telefono

Prima versione: chiedere la traduzione a [Offline Translator](https://github.com/DavidVentura/offline-translator)
(GPL-3.0, su F-Droid), che espone un servizio locale ad altre app: `ITranslationService.aidl`, con doppia licenza GPL e
MIT, presente anche nella 0.8.8. Screenlate Offline resta senza `INTERNET`.

- Si collega scrivendo un'altra implementazione di `SentenceTranslation` al posto di `NoSentenceTranslation`: quando
  `available` è vero il popup mostra il pulsante, e la traduzione arriva anche nelle note. La frase non va nei log.
- Usare `translateHtml` e indicare sempre la lingua di partenza. Nel codice attuale `translate` scrive il testo tradotto
  nei log di sistema (`AidlTranslationService.kt`), `translateHtml` solo la lunghezza. Ricontrollarlo nella versione
  installata.
- Codifica l'HTML della frase prima di inviarla e decodifica il risultato.
- Da Android 11 serve una voce `<queries>` nel manifest per vedere l'altra app.
- Modelli da scaricare in Offline Translator: cinese-inglese 38 MB per i caratteri semplificati e 38 MB per i
  tradizionali; inglese-italiano 27 MB. L'italiano passa dall'inglese, quindi è meno preciso.
- Se l'app o il modello mancano, dirlo con parole chiare e continuare a mostrare parole e pinyin.
- Un modello così piccolo può sbagliare proprio le espressioni idiomatiche: il significato del dizionario resta sempre
  visibile accanto alla traduzione, e la traduzione è indicata come automatica.

Dopo, se serve: includere il motore di traduzione nell'app, per non dipendere da un'altra app che ha accesso alla rete.

**Fatto quando:** con entrambe le app installate la frase appare tradotta; senza Offline Translator tutto il resto
funziona; nei log delle due app non compare testo della frase.

## Idee per dopo

- Pinyin sopra tutto il testo dello schermo, senza toccare le parole.
- Colonne verticali molto vicine: oggi non vengono lette.
- Ignorare la bolla stessa e i loghi nel testo riconosciuto.
- Pubblicazione su F-Droid: tesseract4android arriva da JitPack e MNN si compila da sorgente, da verificare.
