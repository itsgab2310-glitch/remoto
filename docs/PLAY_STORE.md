# Checklist per la pubblicazione su Google Play

## 1. Account e prerequisiti
- [ ] Account sviluppatore Google Play (quota una tantum di 25 USD). Gli account personali nuovi devono superare il **test chiuso** (almeno 12 tester per 14 giorni) prima della produzione: verifica i requisiti attuali nella Play Console.
- [ ] Verifica dell'identità dello sviluppatore completata.
- [ ] Keystore di release salvato in un posto sicuro (vedi README). Consigliato: **Play App Signing**, cioè caricare la chiave di upload e lasciare a Google la chiave di firma.

## 2. Build
- [ ] Incrementa `versionCode` e `versionName` in `app/build.gradle.kts`.
- [ ] `./gradlew test testDebugUnitTest :app:lintDebug` verde.
- [ ] Genera l'**Android App Bundle**: `./gradlew :app:bundleRelease` (Play richiede `.aab`, non `.apk`).
- [ ] `targetSdk` conforme al requisito annuale di Google Play (oggi 36).
- [ ] Prova l'AAB/APK di release (R8 attivo) su almeno un telefono reale con ogni marca disponibile.

## 3. Scheda dello Store
- [ ] Nome: **Remoto – Telecomando TV**. Non usare marchi altrui nel nome o nell'icona.
- [ ] Descrizione breve (80 caratteri), per esempio: «Telecomando TV gratis per Sony, Samsung, LG, Google TV, Fire TV, Roku e Sky Q».
- [ ] Descrizione lunga. Le marche si possono citare solo per indicare la compatibilità, senza loghi e con una nota del tipo «Remoto non è affiliata ai produttori citati».
- [ ] Icona 512×512, grafica in evidenza 1024×500, almeno 2 screenshot del telefono.
- [ ] Categoria: *Strumenti* (o *Video player ed editor*). Tag: telecomando, TV.
- [ ] Email di contatto e URL della **privacy policy**: pubblica `docs/PRIVACY.md` (per esempio con GitHub Pages) dopo aver compilato i campi tra [ ].

## 4. Contenuti dell'app (Play Console → Criteri dell'app)
- [ ] **Privacy policy**: URL pubblico.
- [ ] **Annunci**: «No, l'app non contiene annunci».
- [ ] **Acquisti in-app**: nessuno.
- [ ] **Accesso all'app**: nessun login richiesto. Spiega che serve una TV nella stessa rete per provarla.
- [ ] **Classificazione dei contenuti**: questionario IARC → tutti i contenuti «No» (utility).
- [ ] **Pubblico di destinazione**: 13+ o 18+, cioè non rivolta ai bambini.
- [ ] **App per notizie / governative / finanziarie / salute**: No.

## 5. Sicurezza dei dati (Data safety)
Risposte coerenti con il codice attuale:
- [ ] «L'app raccoglie o condivide dati utente?» → **No**. I dati restano sul dispositivo e non vengono trasmessi fuori dal dispositivo; la comunicazione con la TV in rete locale non è considerata raccolta.
- [ ] Riconoscimento vocale: è il servizio di sistema (Google) a elaborare l'audio, non l'app. Se un revisore lo chiede, spiegalo; l'app riceve solo testo e non lo trasmette.
- [ ] «I dati sono criptati in transito?» → sì dove la TV lo supporta (TLS per Android TV, Samsung, LG); non applicabile in generale, perché nessun dato lascia il dispositivo.
- [ ] «Gli utenti possono chiedere la cancellazione?» → sì: «Dimentica tutte le TV» o disinstallazione.

## 6. Permessi e policy sensibili
- [ ] `RECORD_AUDIO`: usato solo per i comandi vocali e chiesto al momento con una spiegazione.
- [ ] `POST_NOTIFICATIONS`: solo per il telecomando nella notifica, facoltativo.
- [ ] `RECEIVE_BOOT_COMPLETED`: ripristina la notifica, se attivata.
- [ ] `CHANGE_WIFI_MULTICAST_STATE` / rete: ricerca delle TV (mDNS/SSDP).
- [ ] Nessun permesso di localizzazione: l'app non legge il nome del Wi-Fi.
- [ ] Nessun `QUERY_ALL_PACKAGES`, nessun servizio di accessibilità, nessun permesso SMS/telefono.
- [ ] **Traffico in chiaro (HTTP)**: consentito solo perché molte TV parlano HTTP in rete locale (Sony, Roku, Sky Q, SSDP). Spiegalo se richiesto. L'app non contatta internet.
- [ ] **Fire TV / ADB**: l'app usa il debug ADB che l'utente attiva da solo sul proprio dispositivo. Non è un modo per aggirare protezioni e non installa nulla. Descrivilo in modo trasparente nella scheda.
- [ ] **Permesso di rete locale (versioni future di Android)**: le prossime versioni di Android potrebbero richiedere un permesso esplicito per l'accesso alla rete locale. Verificalo quando aggiorni `targetSdk` e aggiungi il permesso con una spiegazione nell'app.

## 7. Uscita
- [ ] Test interno → test chiuso (requisito tester, vedi punto 1) → produzione con rilascio graduale (per esempio 20%).
- [ ] Monitora *Android vitals* (crash e ANR) nella Play Console. L'app non include SDK di crash reporting, per scelta di privacy.
