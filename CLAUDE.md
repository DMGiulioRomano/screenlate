# CLAUDE.md

Fork di [Screenlate](https://github.com/v1p3rrr/screenlate) (GPL-3.0). Obiettivo: leggere il cinese sopra le altre app
Android (manhua, giochi, sottotitoli impressi, foto) **senza rete, senza componenti proprietari e senza telemetria**.

Prima di lavorare leggi `fork/PIANO.md`: dice qual è il prossimo passo, i criteri per chiuderlo e i punti del codice già
individuati.

## Istruzioni che valgono

- Valgono queste, non quelle di `AGENTS.md`: quel file è dell'autore originale e parla del suo computer, del suo telefono
  e del suo modo di lavorare (russo, push su `main`, memoria locale). Non modificarlo, così gli aggiornamenti
  dall'originale non vanno in conflitto.
- `docs/architecture.md`, `docs/development.md` e `ai/notes/` sono invece una buona documentazione tecnica: usali.
- Con l'utente si parla in **italiano**, senza emoji. Codice, commenti e messaggi di commit restano in **inglese**, come
  nel resto del progetto. Il corpo delle pull request è in italiano.

## Regole che non si violano

1. **Il testo letto non esce dal telefono.** Niente `INTERNET`, niente ML Kit, Firebase, Play Services o altre librerie
   proprietarie, niente servizi online. Nessuna eccezione "temporanea" fuori da quelle già elencate.
2. **`fork/privacy-rules.json` può solo accorciarsi.** `known` elenca ciò che resta da togliere. Se il controllo trova
   qualcosa di nuovo, togli la causa: non aggiungerla all'elenco e non allargare `allowed_permissions` senza chiedere
   all'utente. Quando una voce sparisce dall'APK, cancellala da `known`: finché resta, il controllo fallisce.
3. **Nei log non finisce mai** testo riconosciuto, parole cercate, frasi o contenuto delle note.
4. **Il repository è pubblico.** Non aggiungere screenshot dell'utente, dati personali, dizionari o modelli scaricati, né
   chiavi. Le immagini di prova si generano da testo scritto apposta.
5. **La chiave di firma non si tocca.** Non modificare il job `sign` di `.github/workflows/offline-apk.yml` e non
   stampare, copiare o usare altrove i segreti `OFFLINE_*` senza una richiesta esplicita dell'utente.
6. Ogni codice o dato di terzi aggiunto ha una voce in `NOTICE` e una licenza compatibile con la GPL-3.0.

## Git

- Mai lavorare su `main`. Un branch per modifica: `feat/...`, `fix/...`, `refactor/...`. Solo refusi e documentazione
  possono andare direttamente su `main`.
- Commit piccoli e atomici a ogni passo significativo.
- **Mai `Co-Authored-By: Claude`** né altre attribuzioni, nei commit o nelle pull request.
- **Il merge lo decide solo l'utente.** Non fare merge e non attivare l'auto-merge.
- Le pull request vanno sul fork, mai sull'originale. `gh` in un fork propone l'originale, quindi indica sempre il
  repository: `gh pr create --repo DMGiulioRomano/screenlate --base main`. Non aprire issue, commenti o pull request su
  `v1p3rrr/screenlate`.
- La prima riga del corpo della pull request è `Closes #N` (in inglese, una riga per issue) oppure `No issue: <motivo>`.
- Nella stessa pull request aggiorna lo stato in `fork/PIANO.md`.

## Compilare e provare

Compila GitHub Actions, non serve farlo in locale o nella sessione cloud:

| Workflow | Quando | Cosa fa |
|---|---|---|
| `offline-apk.yml` | a ogni push su un branch di lavoro | APK arm64 di release, controllo privacy, firma |
| `ci.yml` | sulle pull request | build di debug, test unitari, lint, test delle pagine web |
| `fdroid-repo.yml` | solo a mano, da `main`: lo avvia l'utente | pubblica l'APK firmato nell'archivio F-Droid (`fork/ARCHIVIO-FDROID.md`) |

- Prima di ogni commit esegui ciò che gira senza Android SDK: `python3 -m unittest discover -s fork` e, se hai toccato
  le pagine del popup, `npm --prefix scripts/page-tests ci && npm --prefix scripts/page-tests test`.
- La logica nuova ha i suoi test. Scrivi prima il test, poi il codice.
- Una pull request è pronta quando **entrambi** i workflow passano. Se uno fallisce, leggi il log e correggi la causa:
  non disattivare test, lint o controlli per farlo passare.
- Per compilare anche in una sessione cloud, l'ambiente deve autorizzare `dl.google.com` e `jitpack.io`, e servono
  piattaforma 37, NDK 29.0.14206865 e CMake 3.31.6 (vedi `.github/actions/setup/action.yml`).
- **Una sessione cloud non ha il telefono.** Chiudi la pull request con una sezione `## Da provare sul telefono`: passi precisi e
  risultato atteso. Le prove le fa l'utente con una sessione sul suo Mac. Non scrivere che una cosa funziona sul telefono
  se nessuno l'ha provata.

## Codice

- **Differenze minime dall'originale.** Preferisci togliere un modulo o sostituire un'implementazione dietro la sua
  interfaccia, invece di riscrivere file grandi. Il codice nuovo sta in file nuovi, quello che non è dell'app in `fork/`.
- Segui lo stile dei file vicini e le regole di architettura di `docs/architecture.md` (Hilt, Room, DataStore, dipendenze
  verso l'interno).
- L'app gira da Android 7 (`minSdk 24`). Il telefono dell'utente è un arm64 con Android 11 e poca memoria libera: niente
  modelli o cache pesanti tenuti in memoria senza motivo.
- Testi dell'interfaccia: `TranslationsTest` pretende ogni stringa in tutte le 27 lingue. Quelle del fork vanno in file
  separati (`fork.xml`), in inglese e in italiano; vedi il passo 3 del piano.

## Aggiornamenti dall'originale

`git fetch https://github.com/v1p3rrr/screenlate.git main`, poi merge su un branch dedicato e pull request. Il controllo
privacy dice se l'originale ha introdotto qualcosa di nuovo da togliere. Fallo solo se l'utente lo chiede.
