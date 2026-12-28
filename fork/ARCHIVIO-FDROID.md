# L'archivio F-Droid di Screenlate Offline

L'app non ha la rete e non si aggiorna da sola: se ne occupa il client F-Droid, che controlla un archivio nostro su GitHub
Pages. Online c'è solo l'ultima versione.

Indirizzo: `https://dmgiulioromano.github.io/screenlate/fdroid/repo`

## Una volta sola: la chiave dell'indice

L'indice dell'archivio ha una chiave sua, diversa da quella dell'APK. Si crea sul proprio computer:

```bash
keytool -genkeypair -keystore indice-fdroid.p12 -storetype PKCS12 -alias indice-fdroid -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Screenlate Offline F-Droid"
```

La sua impronta, da annotare, è la riga `SHA256` di:

```bash
keytool -list -v -keystore indice-fdroid.p12 -alias indice-fdroid
```

In GitHub, Settings → Secrets and variables → Actions, servono tre segreti:

| Segreto | Contenuto |
|---|---|
| `FDROID_KEYSTORE_BASE64` | il risultato di `base64 -i indice-fdroid.p12` |
| `FDROID_KEYSTORE_PASSWORD` | la password scelta |
| `FDROID_KEY_ALIAS` | `indice-fdroid` |

Il file e la password vanno conservati fuori dal repository. Se si perdono, l'archivio va aggiunto di nuovo su ogni
telefono; l'app installata non ne risente.

In Settings → Pages la sorgente (Source) deve essere **GitHub Actions**.

## Pubblicare

1. Unisci la pull request con **Create a merge commit**. Con "Squash" o "Rebase" il numero di versione può non superare
   quello della build di prova già installata, e il telefono non vedrebbe l'aggiornamento.
2. Aspetta che "Offline APK" sia verde su `main`.
3. Actions → **F-Droid archive** → Run workflow, sul branch `main`.

Pubblica solo quando serve: ogni versione è un download di circa 89 MB. Il workflow usa l'APK già firmato e si ferma,
spiegando perché, se l'APK manca o è scaduto (30 giorni), se la firma non è la nostra, se il controllo privacy fallisce o se
il numero di versione non supera quello online. Se dice che l'APK è scaduto, avvia prima "Offline APK" su `main`.

Dopo la pubblicazione l'indirizzo può mostrare la versione precedente per una decina di minuti.

## Aggiungere l'archivio al client F-Droid

1. Apri il riepilogo dell'ultima esecuzione di "F-Droid archive" e copia l'indirizzo completo, che finisce con
   `?fingerprint=` e l'impronta.
2. In F-Droid: Impostazioni → Repository → aggiungi, e incolla l'indirizzo.
3. **Prima di confermare, confronta l'impronta** mostrata da F-Droid con quella annotata creando la chiave. Devono essere
   uguali, a parte spazi e due punti. Se non lo sono, non aggiungere l'archivio.
4. Se l'app è già installata, F-Droid propone l'aggiornamento sopra quella presente: dizionari e impostazioni restano. Non
   disinstallarla.

Per non consumare dati mobili, nelle impostazioni di F-Droid lascia i download automatici solo con il Wi-Fi.

Una volta aggiunto l'archivio, F-Droid accetta solo indici firmati con quella chiave: se un giorno segnala una firma diversa,
non è un nostro aggiornamento.
