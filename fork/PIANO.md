# Piano di Screenlate Offline

Aggiornato il 29/12/2026. Ogni passo è una pull request, o più d'una dove indicato. Si passa al successivo solo dopo il
merge e la prova sul telefono.

| Passo | Cosa | Stato |
|---|---|---|
| 0 | Fork, compilazione firmata, controllo privacy | fatto |
| 1 | Prova sul telefono dell'app ancora com'è | in corso: provate le immagini generate, vedi sotto cosa resta |
| 2 | Togliere ML Kit, servizi online e `INTERNET` | fatto, traffico misurato: 0 byte |
| 2e | Aggiornamenti da un archivio F-Droid nostro | fatto: il telefono si aggiorna da lì |
| 3 | Schermata "frase intera" | fatto: provata sul telefono, restano copia, condividi e note Anki |
| 4 | Traduzione della frase sul telefono | fatto: provata sul telefono e pubblicata nell'archivio, vedi sotto cosa resta |
| 4b | Correzioni nate dalla prova su video veri | provate sul telefono, da riprovare gli spazi dei sottotitoli |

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
senza perdere dizionari e impostazioni. **Fatto il 29/12/2026:** l'archivio è pubblicato e il telefono si è aggiornato da
lì, da 102001603 a 102001604, conservando dizionari, impostazioni e servizio di accessibilità.

## Passo 3: la frase intera

Dal popup, un pulsante (e una voce nel menu della bolla) apre la frase della parola puntata, sopra l'app che si sta usando;
funziona anche dalla schermata Cerca. "Indietro" riporta al popup di prima. Compare solo per il cinese.

1. In alto **la frase completa con il pinyin** sopra ogni carattere, con i colori dei toni se attivi, e i pulsanti per
   ascoltarla, copiarla e condividerla. Punteggiatura, numeri e testo latino restano, senza pinyin.
2. Sotto, **le parole nell'ordine della frase**, ognuna con pinyin e primo significato; un tocco apre la voce completa.
3. **Le espressioni idiomatiche come blocco unico**, con un'etichetta e il loro significato; un tocco mostra anche le singole
   parole.
4. Dove due divisioni sono plausibili, sotto la prima c'è l'altra ("Oppure: …"); un tocco le scambia.

La traduzione si è aggiunta con il passo 4.

Com'è fatto (`overlay/.../wholesentence`, `whole-sentence.js`):

- **Divisione** (`WordDivision`): si cercano nel dizionario le parole che iniziano da ogni carattere e si sceglie la
  divisione più probabile secondo le frequenze di `wordfreq`. Un'altra si mostra solo se è abbastanza vicina alla prima. Senza
  un dizionario di frequenza attivo vale la parola più lunga, e la schermata lo dice.
- **Letture** (`WordReadings`): un carattere con più letture prende quella della parola a cui appartiene. Quando è una parola da
  solo decidono le parole vicine (得, 地, 了, 过, 只, 长, 还), poi una tabella di letture abituali, poi la lettura con più
  significati nel dizionario.
- **La parola del testo prima dei rimandi** (`Redirects.kt`): il Wikizionario cinese-inglese ha voci "non-lemma" che portano a
  un'altra parola (在 → 再 "misspelling", 也 → 猶), e la ricerca restituisce anche quella. Valgono sempre le voci della parola
  scritta, di qualunque dizionario attivo; quelle raggiunte con un rimando servono solo se la parola non ne ha di proprie
  (部份 → 部分). Un rimando non presta nemmeno la frequenza, l'etichetta o il tipo di parola, e vale per più caratteri solo se
  le due grafie si assomigliano e si leggono uguali: 河里 non diventa 合理. Un rimando fra semplificato e tradizionale è la
  stessa parola.
- **Cognomi** (`mergeSameWords`): CC-CEDICT ha circa 1.600 parole anche con la maiuscola del cognome (Néng e néng). Le due voci
  erano unite con la lettura della prima, quasi sempre il cognome. Ora la voce unita ha la lettura e i significati della
  parola per primi, anche nel popup e nelle note Anki; i nomi propri tengono la maiuscola.
- **Righe spezzate** (`BrokenSentence`): le righe di un paragrafo e le colonne verticali erano già unite. Ora si uniscono anche
  le righe centrate di lunghezza diversa, tipiche di sottotitoli e fumetti, se sono vicine, alte uguali e nessuna chiude la
  frase. Le note Anki tengono la frase di prima.
- **Parti comuni con le note Anki:** `walkSentence` in Kotlin e `HeadwordReading.inSentence` nella pagina. I test fissati
  prima della modifica dicono che le note restano uguali.
- **Ascolto:** passa da `AudioPlayer`, quindi solo voci installate sul telefono. Una frase nuova o il popup chiuso lo fermano.

**Il segno delle espressioni si legge dai dizionari**, non da un elenco nel codice; un dizionario senza segni funziona lo
stesso, senza etichette. Contato sul CC-CEDICT incluso nell'APK (versione del 28/12/2026):

| Segno in CC-CEDICT | Voci | Etichetta |
|---|---|---|
| `(idiom)` | 10.220 | Modo di dire |
| `(proverb)` | 113, per esempio 三天打鱼，两天晒网 | Proverbio |
| `(saying)` | 69, per esempio 一分耕耘，一分收获 | Detto |
| `(expr.)` | 4 | nessuna |

Nel Wikizionario cinese-inglese i tag sono `prov` (843 voci), `fig` (1.448), `phrase` (9.797) e `idio` (9.150 righe),
ricontrollati sul file incluso nell'APK. Solo `prov` dà un'etichetta: `phrase` comprende anche espressioni come 算了, e `idio`
parole come 矛盾 e 百分之百.

马马虎虎, 吃醋, 拍马屁, 穿小鞋, 炒鱿鱼 e 不好意思 sono in CC-CEDICT senza segno: restano un blocco unico senza etichetta.
说曹操曹操到 non è una voce così com'è: le voci sono 说曹操曹操就到 e 说曹操，曹操到, che rimanda alla prima. La schermata prova
quindi anche la forma con la virgola e segue il rimando.

**Controllo con i dati veri.** Sulle 3.000 parole cinesi più frequenti di wordfreq, con il motore di ricerca vero e i cinque
dizionari dell'APK in un emulatore, la schermata mostrava un'altra parola in 113 casi e ora in nessuno.

**Cosa la divisione sbaglia ancora:**

- Una parola comune vince anche dove la frase ne chiede due, e l'alternativa non si vede: 他才能举起 tiene 才能, 他穿着大衣
  tiene 穿着 letto chuānzhuó ("abbigliamento").
- In altri casi la prima divisione è sbagliata ma quella giusta è sotto "Oppure": 他骑在马上 (马 + 上), 他将来北京工作
  (将 + 来), 两个人 (个 + 人).
- I nomi di persona che non sono nel dizionario si dividono in caratteri. Un cognome da solo che è anche una parola prende
  il significato di quella: 李 in 李先生 è "prugna", e il cognome si legge nella voce completa.
- Qualche tono neutro (精神, 过去, 看见) e le letture dei caratteri rari usati da soli possono essere quelle meno comuni.

**Fatto quando:** le frasi delle schermate di prova mostrano pinyin e parole corretti; almeno dieci espressioni idiomatiche
comuni risultano come blocco unico; la schermata si usa sopra le altre app in verticale e in orizzontale; la frase compare
entro circa un secondo sul telefono di prova. **Fatto: provato dall'utente il 29/12/2026** sul telefono (Android 11).
Apertura, ritorno, alternative, modi di dire, righe spezzate, testo verticale, ascolto, orizzontale e velocità vanno bene.
Anche le correzioni ai rimandi, alle maiuscole e alla rotazione in Cerca: 77 parole comuni a rischio, tutte giuste. Restano
da provare copia, condividi e note Anki.

## Passo 4: la traduzione sul telefono

La frase cinese si traduce in italiano o in inglese chiedendo a
[Offline Translator](https://github.com/DavidVentura/offline-translator) (GPL-3.0, su F-Droid), installata sullo stesso
telefono. Screenlate Offline resta senza `INTERNET`. Senza quell'app tutto resta come prima.

**Cosa si vede:**

- In "Frase intera", sotto la frase e sopra le parole, un blocco **Traduzione automatica** che parte da solo e si può
  copiare. Pinyin e parole non lo aspettano.
- Nel popup il pulsante di traduzione, e nelle note Anki `{sentence-translation}` con lo stesso testo.
- In Impostazioni la voce **Traduzione della frase**: acceso/spento, lingua di arrivo e stato (app non installata, firma non
  riconosciuta, lingue mancanti, pronta), con cosa fare. La scelta entra nel backup, nella parte "Aspetto del popup".
- I modi di dire restano spiegati dal dizionario accanto alla traduzione, perché un modello così piccolo può sbagliarli.

**Cosa scaricare in Offline Translator:** cinese semplificato e, per l'italiano, italiano. Per ogni lingua l'app scarica i due
versi e il riconoscimento dei caratteri: cinese e italiano insieme sono circa 154 MB, più 46 MB dell'app. L'inglese è compreso.
Il cinese tradizionale non serve. Sul telefono sono bastate le voci "Traduzione" delle due lingue, 147 MB scaricati. L'italiano
passa dall'inglese, quindi è meno preciso e la prima traduzione è più lenta.

Com'è fatto (`overlay/.../translate`):

- **Interfaccia:** `OfflineSentenceTranslation` prende il posto di `NoSentenceTranslation`. I quattro file AIDL sono copiati
  dalla 0.9.0 (commit `cfd92e985fbcc33a02a3765e286e83ab9d2f5d79`), con la loro licenza e una voce in `NOTICE`.
- **Firma** (`TranslatorApp`): la frase va solo all'app firmata con il certificato che F-Droid ammette (SHA-256
  `2b3806e7…4db3e1fb`), ricontrollato dopo il collegamento. Se l'autore cambia chiave, qui va aggiornata.
- **Collegamento** (`TranslatorClient`): si apre quando serve e si chiude dopo 30 secondi senza richieste. Tempo massimo 10
  secondi per collegarsi e 30 per rispondere, perché il servizio in certi casi non risponde. Una frase alla volta; una
  risposta in ritardo non finisce sotto un'altra frase.
- **Solo `translateHtml`:** `translate` scrive il testo tradotto nei log di sistema, e un test fallisce se qualcuno la usa. La
  lingua di partenza è sempre indicata; i caratteri speciali HTML si codificano e si decodificano.
- **Tradizionale:** la frase si converte in semplificato con la tabella del progetto e si chiede `zh`. A schermo resta com'è.
- **Log:** né la frase, né la traduzione, né i messaggi di errore ricevuti. Un test lo controlla.

**Quanto è affidabile la conversione.** Misurata il 29/12/2026 su circa 66.000 frasi semplificate (recensioni e giornali del
pacchetto `snownlp`), portate in tradizionale con OpenCC e riconvertite: tornano identiche il 98,5% con la grafia standard e
di Taiwan, il 96,9% con quella di Hong Kong. Meno di 2 caratteri su mille sono diversi. Quasi sempre non cambia nulla: 著名
diventa 着名 e si traduce bene. Alcuni caratteri però il modello non li riconosce e la parola sparisce dalla traduzione: 噁心
diventa 𫫇心 e "nausea" si perde, 反覆 resta 覆 e "ripetutamente" si perde. Lo stesso può succedere con 藉口, 回覆 e con le
grafie di Hong Kong 衞 e 閲. Dal passo 4b un piccolo elenco (`SimplifiedSpelling`) corregge queste parole, solo nella
richiesta.

**Provato in un emulatore il 29/12/2026** con l'APK arm64 0.9.0 di F-Droid e i modelli veri, su Android 15 e 16: app
assente, la stessa app firmata con un'altra chiave, installata mentre Screenlate è aperto, lingue mancanti, processo
ucciso a metà, scollegamento, app tolta, "Frase intera", pulsante del popup sopra un'altra app e tutti gli stati nelle
impostazioni. 26 frasi tradotte in italiano e in inglese; la prima ha richiesto 4,6 secondi, le altre da 0,3 a 3. Nei log
di sistema di entrambe le app non c'era testo delle frasi o delle traduzioni. Negli emulatori di Android 11 e 14 il motore
si chiude con un errore, quasi certamente perché lì il processore ARM è simulato: Android 11 va quindi provato sul
telefono vero.

**Com'è la traduzione:** buona sulle frasi semplici, sbagliata su molti modi di dire, come previsto. 他吃醋了 "Era geloso", ma
你这样做是画蛇添足 "Lo fai dipingendo i serpenti", 昨天老板炒了他的鱿鱼 "Il capo ha sparato ieri i suoi calamari", 他骑在马上
"Stava cavalcando subito". Tutti i risultati sono nella pull request del passo 4.

**Da sapere:** usata direttamente, cioè scrivendo o condividendo testo nella sua schermata, Offline Translator scrive quel testo
nei log di sistema (`LanguageDetector.kt`). Con le richieste di Screenlate non succede, perché la lingua è già indicata.

**Provato sul telefono il 29/12/2026** (Android 11, versione 102001642, pull request 10 unita e pubblicata nell'archivio
F-Droid). Prima traduzione in circa 1,3 secondi a freddo, 0 byte di traffico durante le traduzioni, nessuna frase nei log.
Offline Translator occupa circa 435 MB di memoria mentre traduce. Su 7 frasi di video veri: 2 giuste, 1 a metà, 4 sbagliate.

**Resta da provare:** note Anki, backup della scelta, uso lungo in un gioco, manhua veri.

Dopo, se serve: includere il motore di traduzione nell'app, per non dipendere da un'altra app che ha accesso alla rete.

**Fatto quando:** con entrambe le app installate la frase appare tradotta; senza Offline Translator tutto il resto
funziona; nei log delle due app non compare testo della frase.

## Passo 4b: correzioni dalla prova su video veri

- **Sottotitoli bilingui.** La traduzione stampata sopra o sotto il cinese finiva nella frase: le due righe sono così vicine
  che il riconoscimento ne fa un paragrafo. Ora il cinese le separa per scrittura (`BilingualLines`), quindi l'altra lingua
  resta fuori anche da copia, ascolto, traduzione e note. Un nome latino o un numero su una riga sua fra due righe cinesi resta.
- **Spazi al posto delle virgole.** Li perde il modello: li legge di rado, soprattutto quelli stretti. `PrintedPauses` li
  rimette con la distanza fra i caratteri e con la probabilità di uno spazio che il modello calcola comunque. La prima
  regola trovava 88 spazi su 100 su sottotitoli generati e puliti, ma **2 su 7 su un video vero** (telefono, 29/12/2026).
  Rifatta la misura con le stesse frasi in grassetto con bordo nero su fotogrammi compressi in H.264, spazi di 0,22-0,30
  caratteri: 38 su 100. Li scartava la soglia sulla probabilità, ora 0,02 invece di 0,1, con lo spazio che deve spiccare sul
  resto della riga: 68 su 100, e nessuno di troppo su circa 63.000 coppie senza spazio nelle righe lette bene, comprese
  lettere distanziate e colonne verticali. Più in basso cominciano gli spazi inventati. Sul video vero è da riprovare. Nella
  richiesta di traduzione lo spazio diventa una virgola. Resta fuori lo spazio così largo che il testo viene letto come due
  righe separate.
- **Parola che contiene il carattere puntato.** Su 牲 il popup mostra prima 牺牲 (`WordAround`, con la divisione di "Frase
  intera"), poi quello che mostrava già. Le ricerche dei caratteri vicini si riusano. Con i dizionari compresi nell'app, su un
  computer: 1,3 millisecondi prima, circa 2,2 ora muovendosi lungo una riga e circa 6 puntando un punto nuovo. Sul telefono:
  mediana 16 millisecondi, massimo 78.
- **得 letto děi** anche prima di un avverbio e del suo verbo (你得好好想想). Dopo un nome (妈妈得走了) resta "de".
- **Parole tradizionali nella traduzione:** 噁心, 反覆, 回覆, 藉口, 衞, 閲.

**Provato sul telefono il 29/12/2026** (APK `09637ba`): vanno bene sottotitoli bilingui, parola puntata, 得, parole
tradizionali e velocità. Restano da riprovare gli spazi, con la regola nuova.

**Fatto quando:** le prove elencate nella pull request passano sul telefono.

## Idee per dopo

- Pinyin sopra tutto il testo dello schermo, senza toccare le parole.
- Colonne verticali molto vicine: oggi non vengono lette.
- Ignorare la bolla stessa e i loghi nel testo riconosciuto.
- Pubblicazione su F-Droid: tesseract4android arriva da JitPack e MNN si compila da sorgente, da verificare.
