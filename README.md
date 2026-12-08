# Remoto

Remoto trasforma il telefono Android nel telecomando della TV. È **gratuita, senza pubblicità e senza acquisti**, e funziona **tutta in locale**: nessun account, nessun server, nessun tracker.

| Marca / dispositivo | Protocollo | Abbinamento |
|---|---|---|
| Sony Bravia (Google TV / Android TV) | Android TV Remote v2 + Bravia REST/IRCC | Codice di 6 caratteri sulla TV (+ PIN o chiave pre-condivisa per le funzioni Sony) |
| Google TV, Chromecast con Google TV, Philips, TCL, Hisense, Xiaomi | Android TV Remote v2 | Codice di 6 caratteri sulla TV |
| Samsung (Tizen, 2016+) | WebSocket `samsung.remote.control` | «Consenti» sulla TV |
| LG (webOS) | SSAP su WebSocket | «Accetta» sulla TV |
| Amazon Fire TV (Fire OS) | ADB in rete | «Consenti sempre» sulla TV (con *Debug ADB* attivo) |
| Roku | ECP (HTTP) | Nessuno |
| Sky Q (anche Sky Q Mini) | Protocollo Sky Q **non ufficiale** (TCP 49160 + REST locale 9006) | Nessuno |

Non supportati: Chromecast senza telecomando (solo *cast*), Fire TV con Vega OS, Sky Stream e Sky Glass (Sky non permette il controllo in rete), telecomando a infrarossi. Su Sky Q il volume resta sul telecomando della TV e non si avviano app né si scrive testo: Sky non offre un modo per farlo in rete.

## Funzioni

- Scelta della marca, istruzioni di configurazione per ogni TV, ricerca automatica in rete (mDNS + SSDP) o inserimento dell'IP a mano.
- Telecomando completo con D-pad, OK, Indietro, Home, Menu, comandi multimediali, volume e canali. Tenendo premuto, i comandi si ripetono a velocità moderata. I tasti del volume del telefono comandano la TV.
- Tastiera, touchpad a gesti (scorri, tocca, pizzica per il volume), comandi vocali in italiano e inglese.
- Tastierino numerico (pulsante «123» sul telecomando e nei Preferiti): cifre, Indietro e OK, con il numero digitato in evidenza.
- Modalità puntatore del touchpad per il browser della TV (trascina = cursore, tocca = clic, due dita = scorri): LG webOS e Samsung Tizen (best-effort). Sulle altre TV (Fire TV compresa, che senza mouse non mostra il cursore) restano le frecce.
- Avvio rapido delle app, preferiti (app e canali), scene/macro, timer di spegnimento.
- Accensione con Wake-on-LAN, riconnessione automatica, rilevamento della TV di casa.
- Widget, tile nelle Impostazioni rapide, telecomando nella notifica (anche sulla schermata di blocco), scorciatoie dall'icona.
- 5 skin, colore di accento, modalità a una mano e per mancini, vibrazione regolabile, backup e ripristino.
- Accessibilità (TalkBack, font grandi, animazioni ridotte), italiano e inglese.

## Come funziona il collegamento telefono ↔ TV

1. **Stessa rete.** Telefono e TV devono essere collegati allo stesso router. I comandi viaggiano solo nella rete di casa, mai su internet.
2. **Ricerca.** L'app interroga la rete con mDNS (`_androidtvremote2._tcp`, `_googlecast._tcp`, `_amzn-wplay._tcp`) e con SSDP (Sony, Samsung, LG, Roku, Sky Q). Le TV rispondono con nome, modello e indirizzo. In alternativa si inserisce l'IP: l'app prova le porte tipiche di ogni marca.
3. **Abbinamento (una volta).** La TV deve fidarsi del telefono: si usa un codice, una conferma sulla TV oppure una chiave ADB, a seconda della marca. Il risultato è una credenziale (certificato client, token, chiave), salvata **cifrata con il Keystore di Android** e mai inclusa nei backup. Il backup automatico di Android è disattivato: dopo una disinstallazione non resta nulla; solo un file esportato dall'app può ripristinare i dati.
4. **Uso.** A ogni sessione l'app apre un canale verso la TV: TLS + protobuf, WebSocket, HTTP o ADB a seconda della marca. Ogni tasto diventa un piccolo messaggio. La TV risponde con stato di accensione e volume.
5. **Riconnessione.** Se la connessione cade, l'app riprova con attese crescenti (da 1 a 30 s) e si ricollega da sola quando torna la rete. Dopo 30 s in background chiude il canale per risparmiare batteria.
6. **Accensione.** Da spenta la TV non riceve comandi. L'app manda allora un *magic packet* Wake-on-LAN all'indirizzo MAC che ha memorizzato durante l'abbinamento.
7. **Sicurezza.** Per Android TV, Samsung e LG il certificato della TV viene "fissato" al primo collegamento (*trust on first use*). Se cambia, l'app non invia la credenziale e chiede un nuovo abbinamento.

## Architettura

```
app/                 UI Compose, ViewModel, navigazione, widget/tile/notifica/scorciatoie, scene, voce, backup
core/model/          Contratto comune: TvController, TvControllerFactory, RemoteKey, TvError, CredentialStore…
core/connection/     TvSessionManager (sessione, retry, riconnessione), CompositeTvController, WakeOnLan
core/data/           Room (TV salvate, scene), DataStore (impostazioni, preferiti), KeystoreCredentialStore, backup
discovery/           mDNS (NSD), SSDP, ricerca per IP, NetworkMonitor
protocol/androidtv/  Android TV Remote v2 (TLS mutua, protobuf, pairing a codice)
protocol/bravia/     Sony Bravia REST (JSON-RPC) + IRCC (SOAP)
protocol/samsung/    Samsung Tizen (WebSocket)
protocol/lg/         LG webOS (SSAP)
protocol/firetv/     Fire TV (client ADB proprio, shell persistente, sendevent)
protocol/roku/       Roku ECP (HTTP + XML)
protocol/skyq/       Sky Q, non ufficiale (tasti su TCP 49160, stato via REST su 9006)
```

Stack: Kotlin, Jetpack Compose + Material 3, Hilt, Coroutines/Flow, Room, DataStore, WorkManager, Glance. `minSdk` 26, `targetSdk` 36.

Tutti i moduli `protocol/*` e `core/model`, `core/connection` sono **Kotlin JVM puro**: si testano senza emulatore, contro **finte TV** (server TLS, WebSocket, HTTP e ADB simulati nei test).

### Aggiungere una nuova marca

1. Crea un modulo `protocol/<marca>` (copia `build.gradle.kts` da `protocol/roku`) e aggiungilo a `settings.gradle.kts`.
2. Aggiungi il valore a `TvProtocol` in `core/model`.
3. Implementa `TvController` (connessione, `startPairing`/`finishPairing`, `sendKey`, `sendText`, `launchApp`, eventuale volume e stato di accensione) e una `TvControllerFactory` con `@Inject constructor`.
4. Scrivi i test contro una finta TV (vedi `FakeSonyTv`, `FakeSamsungTv`, `FakeRoku`, `FakeSkyQ`).
5. In `app`: aggiungi la dipendenza in `app/build.gradle.kts` e una riga `@Binds @IntoMap @TvProtocolKey(...)` in `di/ControllerModule.kt`.
6. Per la scelta della marca: aggiungi la voce in `feature/brand/BrandChoice.kt` con la sua lista di configurazione e, se serve, il tipo di servizio da cercare in `discovery`.

Nient'altro va toccato: sessione, riconnessione, UI, widget, scene e voce lavorano sull'interfaccia `TvController`.

## Compilare

Requisiti: JDK 17+ e Android SDK (platform 36). In `local.properties` indica `sdk.dir=…`.

```bash
./gradlew test testDebugUnitTest   # tutti i test (JVM + Robolectric)
./gradlew :app:assembleDebug       # APK di debug
./gradlew :app:assembleRelease     # APK di release (firmato se c'è keystore.properties)
```

### Firma di release

Crea `keystore.properties` nella cartella principale. Il file è escluso da git: **non va mai committato**.

```properties
storeFile=/percorso/assoluto/remoto-release.jks
storePassword=…
keyAlias=remoto
keyPassword=…
```

Conserva keystore e password in un posto sicuro: servono per **ogni** aggiornamento futuro. Se si perdono, l'app non si può più aggiornare sopra la versione installata.

## Documenti

- [docs/PLAY_STORE.md](docs/PLAY_STORE.md): checklist per la pubblicazione su Google Play.
- [docs/PRIVACY.md](docs/PRIVACY.md): informativa sulla privacy (IT/EN), pronta da pubblicare.
- [docs/REVIEW.md](docs/REVIEW.md): esito della review di sicurezza, prestazioni e batteria.

## Licenze di terze parti

- `protocol/androidtv/src/main/proto/polo.proto`: derivato da AOSP (Apache-2.0).
- `remotemessage.proto`: derivato da androidtv-remote (MIT) tramite androidtvremote2 (Apache-2.0).
- Il manifest di registrazione LG è quello pubblico usato da lgtv2 (MIT).

Le attribuzioni sono nelle intestazioni dei file.
