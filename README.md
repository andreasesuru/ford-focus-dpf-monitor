# 🚗 DPF Monitor — Ford Focus 1.5 TDCi

<p align="center">
  <img src="screenshots/splash.jpg" width="220" alt="Splash Screen"/>
</p>

<p align="center">
  App Android per il monitoraggio in tempo reale del filtro antiparticolato (DPF)<br/>
  della Ford Focus 1.5 TDCi con centralina EDC17C70, tramite dongle OBD2 Bluetooth.
</p>

<p align="center">
  <img src="https://img.shields.io/badge/versione-4.23-blue"/>
  <img src="https://img.shields.io/badge/Android-8.0%2B%20·%20target%2016-green"/>
  <img src="https://img.shields.io/badge/Kotlin-2.x-purple"/>
  <img src="https://img.shields.io/badge/Android%20Auto-✓-orange"/>
</p>

---

## 📱 Screenshot

<p align="center">
  <img src="screenshots/monitor.jpg" width="220" alt="Monitor"/>
  <img src="screenshots/diagnostica.jpg" width="220" alt="Diagnostica"/>
  <img src="screenshots/storico.jpg" width="220" alt="Storico"/>
  <img src="screenshots/manutenzione.jpg" width="220" alt="Servizi"/>
</p>

## 🚗 Android Auto — Ford Focus Sync 3

<p align="center">
  <img src="screenshots/sync3.jpg" width="480" alt="DPF Monitor su Ford Focus Sync 3"/>
</p>

---

## ✨ Funzionalità

### 🎛 Interfaccia (dalla 4.22)
- Nuovo look **"Cruscotto Ford"**: grafite scuro, blu Ford, numeri tabellari, niente emoji
- Intestazione con veicolo, **chip di connessione** (Connesso / Ricerca / Offline) e pulsante Strumenti
- **Barra di stato** sotto l'intestazione: dice perché il dongle non è collegato e offre l'azione giusta (Riprova, Collega, Concedi, Attiva Bluetooth)
- Pannello **Connessione dongle**: dongle in uso, stato, ultimo dato, ultimi eventi Bluetooth, Riprova / Riconnetti / Cambia dongle / Condividi log
- Navigazione in basso: Cruscotto · Diagnosi · Storico · Servizi (anche con swipe)

### 🔍 Cruscotto (stile v7 dalla 4.23, uguale ad Android Auto)
- Quadranti **Soot** e **Load** (0–320 %, zone verde / ambra / rossa) con lunetta scura, lancetta corta **Rosso ST**, numero grande al centro e autotest all'avvio
- **Spie tonde** stile quadro: spente se tutto è regolare, accese in ambra o rosso con un leggero alone (DPF, batteria, olio, acqua); la spia DPF è la stessa di Android Auto
- Riquadro **rigenerazione** con la spia FAP tonda nel colore dello stato: Inattiva / Possibile / In corso / Completata, con cosa fare col motore, durata ed EGT
- **La Focus in bella vista**, senza riquadro, sulla linea del suolo nel colore della rigenerazione (verde, ambra, rosso; grigio senza dati freschi)
- **Sezione del DPF** con barre a segmenti Soot e Load, sensori EGT e flusso dei gas animato solo a motore acceso
- Mini quadranti **Acqua**, **Olio**, **Boost**, **Batteria** in una riga; odometro, km dal cambio olio, pressione rail
- Rilevamento regen **multi-segnale**: EGT ingresso ≥550 °C, **calo del soot** nel tempo, o esotermia del filtro (uscita ≫ ingresso)

### 📡 Diagnosi
- Grafico **ultimi 5 minuti** con soglia, a scelta tra Soot, EGT ingresso, ΔP e giri
- Sezioni Filtro antiparticolato, Motore e Alimentazione: ogni valore con range normale, **mini grafico** dell'andamento e quadratino di stato
- Valori: Soot, Load, ΔP, EGT in/out, giri, velocità, carico, boost, refrigerante, olio, batteria, rail, aria aspirata

### 🩺 Codici errore (DTC)
- Lettura spia motore dalla centralina: codici **confermati / in sospeso / permanenti**
- Descrizioni in italiano dei codici più comuni (DPF, EGR, common-rail, turbo, candelette)
- Cancellazione codici con conferma (spegne la spia motore)

### 🤖 Assistente AI (opzionale)
- Integrazione **Claude API** con chiave inserita dall'utente (resta solo sul telefono)
- **Spiega codici errore** in linguaggio naturale, con il contesto dei dati live
- **Analizza scansione ECU** per identificare PID sconosciuti (es. diluizione olio) e proporne la formula
- **Monitoraggio costi** in-app (stima locale dai token di ogni risposta)
- Modello selezionabile: Haiku 4.5 / Sonnet 5 / Opus 4.8

### 📋 Storico
- Registrazione automatica di ogni sessione di rigenerazione
- Riepilogo: totali, completate, durata media, calo medio del soot
- Grafico Soot prima / dopo per le ultime 5 rigenerazioni
- Ogni sessione con data, km, durata, **curva soot + EGT** registrata, EGT picco, refrigerante e risultato
- **Salute DPF**: distanza media tra le rigenerazioni con indicatore di stato
- Export report HTML per il meccanico tramite share sheet

### 🔧 Servizi
- Promemoria manutenzione con bordo di stato **verde / ambra / rosso** (In regola, In scadenza, Urgente, Scaduto)
- Scala dei km usati sull'intervallo con la posizione attuale, km fatto e prossimo
- **Tagliando olio gestito automaticamente** dalla centralina (PID 22 0542): si aggiorna da solo ad ogni connessione, senza input manuale — con **intervallo di avviso modificabile**
- Odometro robusto: ultimo valore valido memorizzato, disponibile anche offline, con filtro anti-glitch
- Aggiunta promemoria personalizzati (titolo, intervallo km, ultimo intervento)
- Pulsante **Fatto** con dialogo di conferma + registrazione km per azzerare il countdown
- Pulsanti **Modifica** ed **Elimina** per ogni promemoria
- Notifiche push a 1000 km, 500 km e a scadenza raggiunta (una sola volta per intervallo)

### 🔔 Notifiche
- Notifica persistente con stato DPF durante il monitoraggio (aggiornata ogni 5s)
- Allerta vibrazione + suono personalizzato su regen WARNING e ACTIVE
- Promemoria manutenzione a 1000 km / 500 km / scaduto
- Notifica silenziosa su connessione/disconnessione dongle
- Notifica timer cooldown turbo post-regen

### 🚗 Android Auto / Sync 3 (dalla 4.23)
- Pensata per il **tema scuro** di Android Auto (sul telefono: impostazioni di Android Auto, Tema → Scuro)
- Due schermate (Car App Library 1.7.0, Car API ≥ 6), in alto a destra le icone **Valori** e **Ricollega**; Ricollega è colorata come lo stato del dongle (verde collegato, ambra in ricerca, rosso offline)
  - **Auto**: 3 righe senza scroll, ognuna con la sua spia: **Rigenerazione**, **Filtro DPF** (Soot · Load · ΔP), **Temperature** (EGT in · out · Motore); la Focus Mk3.5 al centro della colonna, senza riquadro, con la linea del suolo nel colore dello stato regen
  - **Valori**: 8 quadranti stile quadro Ford (lunetta, zone colorate, lancetta rossa ST, valore al centro): Soot, Load, Rigenerazione, ΔP filtro, EGT ingresso, EGT uscita, Refrigerante, Olio
- Refrigerante: sotto 70 °C blu, 70–80 arancione, 80–100 verde, sopra 100 rosso
- CarToast su ogni transizione di stato regen
- Host Android Auto più vecchi (Car API < 6): resta la dashboard classica a 3 righe
- Build debug senza dongle: dati simulati per il test sul Desktop Head Unit (icona Ricollega blu)

---

## 🛠 Stack tecnico

| Componente | Tecnologia |
|---|---|
| Linguaggio | Kotlin |
| Connettività | Bluetooth LE (BLE) + SPP |
| Protocollo | OBD2 — ELM327 (PIDs Mode 01 + Ford 22xx) |
| Database | Room (SQLite) — v3 |
| Architettura | StateFlow + LifecycleService |
| UI | View Binding — RecyclerView, MPAndroidChart |
| Auto | Android Car App Library 1.7 (categoria IOT) |
| Notifiche | NotificationCompat — 4 canali |

---

## 🔌 Come funziona

```
Dongle OBD2 (ELM327 BLE)
        ↓ Bluetooth
BleManager — polling ogni ~1.5s
        ↓
DpfRepository (StateFlow<DpfData>)
        ↓              ↓              ↓
MainActivity    DpfScreen (Auto)  DpfForegroundService
  (gauge UI)    (ListTemplate)    (notifiche + storico + manutenzione)
```

1. Il dongle OBD2 si collega alla presa diagnostica della Focus
2. L'app interroga la ECU ogni ~1.5 secondi via BLE
3. I dati aggiornano la UI in tempo reale tramite StateFlow
4. Se viene rilevata una rigenerazione, viene registrata nel database Room
5. Il promemoria tagliando si aggiorna automaticamente dai km ECU
6. Su Android Auto, la dashboard è visibile sul display Sync 3 dell'auto

---

## 📋 PID OBD2 utilizzati

| PID | Descrizione | Confermato |
|---|---|---|
| `22 057B` | DPF Soot % | ✅ |
| `22 0579` | DPF Load % | ✅ |
| `01 7A` | Delta P (pressione differenziale) | ✅ |
| `22 050B` | Km dall'ultima rigenerazione | ✅ |
| `22 0542` | Km dall'ultimo cambio olio | ✅ |
| `22 DD01` | Odometro ECU | ✅ |
| `01 0C` | RPM | ✅ |
| `01 0D` | Velocità | ✅ |
| `01 05` | Temperatura refrigerante | ✅ |
| `01 0B` | Pressione collettore (boost) | ✅ |

---

## ⚙️ Requisiti

- Android 8.0+ (API 26)
- Dongle OBD2 Bluetooth (testato con **Android-Vlink** ELM327 BLE)
- Ford Focus 1.5 TDCi con centralina **EDC17C70**
- Per Android Auto: app installata tramite Google Play (Internal Testing)

---

## 👨‍💻 Sviluppatore

**Andrea Sesuru** · [github.com/andreasesuru](https://github.com/andreasesuru)

---

*Progetto personale — sviluppato per uso privato sul proprio veicolo.*
