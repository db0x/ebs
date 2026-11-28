```
                     __  __            _                      _ __
 ___ ___  ___  ___ _/ / / /  _______ _(_)__    ___ ___  ___ _(_) /
/ -_) _ \/ _ \/ _ `/ / / _ \/ __/ _ `/ / _ \_ (_-</ _ \/ _ `/ / /
\__/_//_/ .__/\_,_/_(_)_.__/_/  \_,_/_/_//_(_)___/_//_/\_,_/_/_/
       /_/ 
```

`ebs` macht die Live-Werte einer Enpal-Photovoltaik-Anlage (Solar, Hausakku,
Netzbezug/-einspeisung, Wallbox) in der GNOME-Shell-Leiste sichtbar — und
erlaubt es, den Ladevorgang der Wallbox von dort aus zu starten und zu
beenden.

## Voraussetzungen

> **Wichtig:** `ebs` liest die Werte nicht aus einer offiziellen API, sondern
> aus der Weboberfläche der Enpal-Monitoring-Software. Es funktioniert deshalb
> nur mit einer **Enpal-PV-Anlage** und deren Monitoring-Software
> **„Solar“ in Release 8.51.x**, erreichbar im eigenen LAN.

Ohne diese Kombination ist das Projekt nicht nutzbar:

* **Andere Hersteller** (SolarEdge, Fronius, SMA, Huawei …) liefern eine
  völlig andere Oberfläche — weder die Seitenstruktur noch die Sensor-Keys
  passen.
* **Andere Releases der Enpal-Software** können funktionieren, sind aber
  ungetestet. Das Backend hängt an konkreten Details der Seite: den Pfaden
  `/deviceMessages` und `/wallbox`, dem Blazor-/SignalR-Aufbau, den Filtern
  „unsupported“/„internal“ sowie den Roh-Keys der Sensoren (siehe
  [Sensoren](#sensoren)). Ändert Enpal daran etwas, bleiben die Werte leer,
  bis das Mapping nachgezogen ist.

Die Release-Nummer steht in der Monitoring-Oberfläche selbst. Zusätzlich
gebraucht werden:

Das Projekt besteht aus zwei Teilen:

| Teil | Verzeichnis | Technik |
|------|-------------|---------|
| Backend | `src/`, `pom.xml`, `Dockerfile`, `docker-compose.yml` | Spring Boot 3.5 / Java 21, im Docker-Container |
| Frontend | `gnome/ebs@db0x.de/` | GNOME-Shell-Extension (GJS, ES-Module) |

```
Enpal-Monitoring-Seite            ebs-Backend                GNOME-Shell-Extension
(Blazor Server, im LAN)   ──▶   (Spring Boot + headless   ──▶   (Panel-Indikator +
  /deviceMessages, /wallbox        Chrome, Port 8888)             Menü, alle 5 s)
```

## Backend

Die Enpal-Monitoring-Seite bietet keine API — sie ist eine Blazor-Server-App,
die ihre Werte erst nach dem Aufbau des SignalR-Websockets ins DOM pusht. Ein
einfaches HTTP-GET liefert deshalb nur eine leere Hülle. Das Backend hält
stattdessen dauerhaft **einen headless-Chrome-Tab** (Selenium) auf der Seite
offen, schaltet dort einmalig die Filter „unsupported“/„internal“ für Inverter
und Batterie frei und liest bei jedem Aufruf den aktuellen DOM-Stand über
jsoup aus (`BrainSnailPage`).

Wichtige Details:

* **Selbstheilung**: Fällt der SignalR-Circuit serverseitig weg (z. B. über
  Nacht), bleibt der Tab technisch am Leben, rendert aber keine Datenzeilen
  mehr. Fehlt `Power.DC.Total`, wird die Chrome-Session verworfen und neu
  aufgebaut.
* **Wallbox-Aktionen** laufen in einer eigenen, kurzlebigen Chrome-Session auf
  `/wallbox`, damit ein Klick das laufende Polling nicht stört.
* **Sparsamkeit**: Alle CSS-Animationen der Seite werden per injiziertem
  Stylesheet abgeschaltet — die Update-Blink-Animation der Tabellenzellen war
  der größte CPU-Fresser des headless Chrome.
* **Container-Hygiene**: `tini` läuft als PID 1 und sammelt Chromes
  Hilfsprozesse ein; der ChromeDriver ist im Image passend zur Chrome-Version
  fixiert, damit der Selenium Manager zur Laufzeit gar nicht erst startet.
  Beides gegen Zombie-Prozesse bei monatelanger Laufzeit.

### Fachlicher Schnitt

Der Code ist nach den Fachlichkeiten geschnitten, dazu zwei geteilte
technische Schichten — denn Sensorwerte *und* Wallbox-Status stehen in
derselben Tabelle, also teilen sich die Domänen einen Browser-Tab statt
jeweils einen eigenen zu öffnen, und ihre Einstellungen liegen in derselben
Datei:

| Package | Inhalt |
|---------|--------|
| `sensor` | Sensor-Enum/-Werte, Ableitung des Batterie-Status, `GET /` |
| `wallbox` | Connector-Status lesen, Laden starten/stoppen, `POST /wallbox/*` |
| `chargeguard` | Ladeende bei geringem Akkustand: Zustand und 30-s-Timer, `GET`/`POST /wallbox/charge-guard` |
| `image` | Rendern von `status.svg` aus den aktuellen Werten, `GET /image` |
| `brainsnail` | geteilte Enpal-Anbindung: headless-Chrome-Session, DOM-Snapshot |
| `store` | geteilte Persistenz: SQLite-Datei, Spring Data JPA, Schema per Flyway |
| `config` | Quell-URL, MVC-Konfiguration, LAN-Beschränkung |

`brainsnail.BrainSnailPage` gibt einen Snapshot für ~1 s unverändert heraus,
damit ein Client-Request, den mehrere Domänen bedienen, das DOM nicht doppelt
liest und parst.

### Sensoren

Die Roh-Keys der Enpal-Seite werden auf ein stabiles Enum gemappt
(`Sensor.java`):

| Sensor | Enpal-Key | Einheit |
|--------|-----------|---------|
| `SOLAR_A` / `SOLAR_B` / `SOLAR_TOTAL` | `Power.DC.String.1` / `.2` / `Power.DC.Total` | W |
| `BATTERY_CHARGE_LEVEL` | `Energy.Battery.Charge.Level` | % |
| `BATTERY_CHARGE_DISCHARGE` | `Power.Battery.Charge.Discharge` | W |
| `POWER_CONSUMPTION` | `Power.Consumption.Total` | W |
| `POWER_EXPORT` | `Power.Grid.Export` | W |
| `PRODUCTION_TOTAL_DAY` | `Energy.Production.Total.Day` | kWh |
| `POWER_CONSUMPTION_TOTAL_DAY` | `Energy.Consumption.Total.Day` | kWh |
| `POWER_EXPORT_TOTAL_DAY` | `Energy.Grid.Export.Day` | kWh |
| `POWER_IMPORT_TOTAL_DAY` | `Energy.Grid.Import.Day` | kWh |

Der Wallbox-Status kommt aus `Status.Wallbox.Connector.1` (OCPP-Werte wie
`Available`, `Preparing`, `Charging`, `SuspendedEV`, …).

### Endpunkte

| Methode | Pfad | Beschreibung |
|---------|------|--------------|
| `GET` | `/` | JSON mit allen Sensorwerten, `batteryStatus` (`charge`/`discharge`/`static`), `wallboxStatus` und Zeitstempel |
| `GET` | `/image` | Status-SVG (Akkustand + aktuelle Solarleistung), gerendert aus `status.svg` |
| `POST` | `/wallbox/start` | Ladevorgang starten |
| `POST` | `/wallbox/stop` | Ladevorgang beenden |
| `GET` | `/wallbox/charge-guard` | Zustand des Akkuwächters: `enabled` und `thresholdPercent` |
| `POST` | `/wallbox/charge-guard` | Akkuwächter ein-/ausschalten und Schwelle setzen |

`POST`-Aufrufe sind auf Aufrufer aus privaten Netzen beschränkt
(`LanOnlyInterceptor`, RFC-1918 + Loopback), weil sie physisch das Verhalten
des Fahrzeugs ändern. `GET` bleibt offen.

### Akkuwächter

Lädt ein Fahrzeug, zieht es den Hausakku mit leer. Der Akkuwächter beendet
deshalb den Ladevorgang, sobald der Hausakku unter eine eingestellte Marke
fällt:

```bash
curl -X POST -H 'Content-Type: application/json' \
     -d '{"enabled":true,"thresholdPercent":40}' \
     http://localhost:8888/wallbox/charge-guard
```

Ein Timer prüft alle 30 Sekunden, ob die Wallbox `Charging` meldet und wie
voll der Hausakku ist — beides aus **demselben** Seiten-Snapshot, Status und
Akkustand beschreiben also immer denselben Moment. Liegt der Akkustand unter
der Schwelle, wird `stopCharging()` ausgelöst und das mit einer Logzeile
festgehalten:

```
🪫 house battery at 37.0 %, below the 40 % threshold - stopping the charge
```

Danach bleibt der Wächter still, bis die Wallbox wieder etwas anderes als
`Charging` meldet — sonst würde er auf jeden Tick erneut klicken, während der
Ladevorgang noch ausläuft.

Erlaubt sind Schwellwerte von **10 bis 90 %**; alles andere quittiert der
Endpunkt mit `400`. Die Einstellung überlebt einen Neustart (siehe
[Einstellungen](#einstellungen)); beim Start steht sie deshalb im Log:

```
🪫 charge guard restored: armed (threshold 40 %)
```

Diese Zeile ist Absicht. Ein scharfer Wächter beendet Ladevorgänge, ohne dass
jemand davor sitzt — nach jedem Neustart soll im Log stehen, dass er es tut,
nicht nur im Menü.

### Einstellungen

Was im Menü der Erweiterung gesetzt wird, gehört nicht in die
`application.yml` — es ändert sich im Betrieb und soll einen Neustart
überleben. Dafür liegt eine **SQLite-Datei** neben dem Container:

```
sqlite> select * from setting;
chargeguard.enabled           | true | 2026-09-19T15:56:49+02:00
chargeguard.threshold-percent | 30   | 2026-09-19T15:56:49+02:00
```

Bewusst Key-Value in einer einzigen Tabelle: jeder weitere Schalter im Menü
ist dann ein neuer Key statt einer Schemaänderung. Typen und Wertebereiche
prüft die jeweilige Domäne, die Datei kennt nur Text. Kämen einmal echte
Fachdaten dazu (etwa ein Verlauf der Tageswerte), bekämen die eine eigene,
typisierte Tabelle — diese hier ist ausdrücklich nur für Einstellungen.

Geschrieben wird nur beim Umstellen im Menü, und dann alle Werte einer
Einstellung in einer Transaktion.

Der Zugriff läuft über **Spring Data JPA** (`store.SettingRepository`). Weil
der Schlüssel vergeben und nicht generiert wird, macht `save()` daraus von
selbst ein Upsert — vorhandene Zeile aktualisieren, neue einfügen. Davor
liegt `store.SettingsStore`; die Domänen sehen weder Repository noch Tabelle,
sondern nur Key und Wert.

Zwei Einstellungen dazu in der `application.yml` sind Absicht:

* **`ddl-auto: validate`** — das Schema gehört Flyway, Hibernate prüft nur,
  dass die Entität dazu passt. Hibernate soll hier nichts anlegen oder
  ändern: SQLite kann kaum `ALTER TABLE`, und genau das ist die schwächste
  Stelle des Community-Dialekts.
* **`open-in-view: false`** — sonst hinge der EntityManager samt der einen
  Verbindung am gesamten Request. `GET /` liest die Monitoring-Seite aus und
  braucht dafür durchaus Sekunden; in der Zeit käme nichts anderes mehr an
  die Datenbank.

#### Schema und Migrationen

Das Schema verwaltet **Flyway**, nicht Hibernate — die Unterstützung für
SQLite steckt direkt in `flyway-core`, ein Zusatzmodul braucht es dafür
nicht. Eine neue Tabelle oder Spalte ist damit eine neue Datei unter
`src/main/resources/db/migration/`:

```
V1__settings.sql          # die Tabelle oben
V2__…                     # was als Nächstes kommt
```

Eine Datenbank aus der Zeit davor trägt die `setting`-Tabelle, aber keine
Flyway-Historie. Flyway würde ein nicht-leeres Schema sonst gar nicht erst
anfassen; `baseline-on-migrate` in der `application.yml` sorgt dafür, dass so
eine Datei stattdessen auf V1 gesetzt wird — die Tabelle ist ja schon da, V1
wird übersprungen, und erst V2 aufwärts läuft wirklich. Eine frische Datei
ist leer und wird regulär ab V1 migriert. Beides passiert von selbst, auf dem
Server ist nichts von Hand zu tun.

`store.SettingsStore` **verschluckt jeden Datenbankfehler** und meldet ihn
nur im Log. Eine kaputte, fehlende oder schreibgeschützte Datei kostet die
Persistenz, nicht den Betrieb: das Backend startet mit den Vorgaben, und eine
Einstellung, die sich nicht schreiben lässt, gilt trotzdem — nur eben bis zum
nächsten Neustart. Aus demselben Grund wird der Datei nicht geglaubt: ein von
Hand verdrehter Wert fällt mit einer Warnung auf die Vorgabe zurück, statt
den Start zu verhindern.

Im Container liegt die Datei unter `/data/ebs.db`, das per Bind Mount aus
`./data` neben der `docker-compose.yml` kommt — damit übersteht sie den
Container-Tausch beim Deploy und landet in jedem Backup, das dieses
Verzeichnis mitnimmt. Ansehen lässt sie sich direkt:

```bash
sqlite3 data/ebs.db 'select * from setting;'      # ggf. mit sudo
```

Das `sudo` liegt daran, dass der Container als root läuft — die Datei gehört
auf dem Host deshalb root. Ohne Container (`mvn spring-boot:run`) landet sie
als `ebs.db` im Arbeitsverzeichnis; der SQLite-Treiber legt fehlende
Verzeichnisse nicht an, deshalb bewusst ohne Unterordner.

### Konfiguration

`src/main/resources/application.yml`:

```yaml
server:
  port: 8888
ebs:
  source: http://192.168.0.48                  # Basis-URL der Enpal-Seite im LAN
```

Überschreibbar per `--ebs.source=…` bzw. `EBS_SOURCE`. Konfiguriert wird nur
die Basis-URL; die Pfade `/deviceMessages` und `/wallbox` hängt die jeweilige
Domäne selbst an.

Daneben steht `EBS_DB` für den Pfad der Einstellungs-Datenbank (Vorgabe
`ebs.db` im Arbeitsverzeichnis, im Container `/data/ebs.db`).

### Bauen und starten

```bash
mvn clean package                    # erzeugt target/ebs-<version>.jar
docker compose up -d --build         # holt das Jar aus target/
```

`docker-compose.yml` reicht die Basis-URL als `EBS_SOURCE` durch — entweder
direkt in der Datei, per `.env` daneben oder beim Start:

```bash
EBS_SOURCE=http://192.168.0.48 docker compose up -d
```

Ohne Compose geht es genauso zu Fuß:

```bash
docker build -t ebs .
docker run -d --name ebs -p 8888:8888 --restart unless-stopped \
  -e EBS_SOURCE=http://192.168.0.48 ebs
```

Lokal ohne Container geht auch `mvn spring-boot:run` — dann muss Chrome
und ein passender ChromeDriver auf dem Rechner vorhanden sein.

### Konfiguration per `.env`

`docker compose` liest eine `.env` neben der Compose-Datei. Vorlage ist
`.env.example`:

```bash
cp .env.example .env      # EBS_SOURCE und EBS_PORT anpassen
```

Optional lässt sich dort auch `EBS_DB` setzen; die Vorgabe `/data/ebs.db`
passt zum Bind Mount in der `docker-compose.yml` und muss nur mit, wenn das
Volume woanders eingehängt wird.

`EBS_SOURCE` ist Pflicht — fehlt sie, bricht Compose mit einer Meldung ab,
statt den Container mit falscher Adresse zu starten. Variablen aus der
aufrufenden Shell haben Vorrang vor der `.env`. Die `.env` selbst ist
`.gitignore`d, sie gehört auf den jeweiligen Rechner, nicht ins Repository.

### Deployment auf den Server

Auf dem Server liegen in einem Verzeichnis:

| Datei | Herkunft |
|-------|----------|
| `Dockerfile`, `docker-compose.yml`, `deploy.sh` | aus dem Repository, bei jeder Änderung mit ausrollen |
| `.env` | einmalig auf dem Server angelegt, siehe oben |
| `data/` | Einstellungs-Datenbank, legt Docker beim ersten Start selbst an — **nicht mit ausrollen, nicht löschen** |
| `target/ebs-<version>.jar` | Ergebnis des Maven-Builds |

Liefert die Pipeline das Jar an anderer Stelle ab, muss der `cp`-Schritt nicht
nachgezogen werden — stattdessen `JAR_FILE` in der `.env` setzen, z. B.
`JAR_FILE=ebs.jar` für ein Jar direkt im Verzeichnis.

Der Deploy ist dann ein einziger Aufruf:

```bash
ssh -i /root/.ssh/id_rsa "$REMOTE_USER@$HOST_IP" 'cd /home/tschwerdt/ebs && ./deploy.sh'
```

`deploy.sh` liegt im Repository und gehört mit auf den Server. Es baut zuerst
und tauscht den Container erst danach — der alte läuft während des Builds
weiter, und ein fehlgeschlagener Build lässt ihn unangetastet. Danach wartet
das Skript auf den Healthcheck (Standard: 300 s, per `HEALTH_TIMEOUT`
anpassbar); kommt das Backend nicht hoch, gibt es die letzten Logzeilen aus
und endet mit Exit-Code 1, der Deploy schlägt also sichtbar fehl. Zum Schluss
werden nur die verwaisten `ebs`-Images abgeräumt — das Label im Dockerfile
sorgt dafür, dass fremde Images auf dem Server unberührt bleiben.

Das Skript ist POSIX-sh und kommt sowohl mit `docker compose` (v2) als auch
mit dem älteren `docker-compose` (v1) zurecht; entsprechend trägt
`docker-compose.yml` einen `version`-Schlüssel, den v2 zwar mit einem Hinweis
ignoriert, ohne den v1 die Datei aber gar nicht erst lesen kann.

Wurde der Container früher von Hand gestartet (`docker run --name ebs …`),
trägt er keine Compose-Labels: Compose erkennt ihn nicht als seinen eigenen,
will einen neuen anlegen und scheitert am belegten Namen. `deploy.sh` räumt
so einen verwaisten Container vor dem Build einmalig weg; von Compose selbst
verwaltete Container bleiben unangetastet.

## Frontend (GNOME-Shell-Extension)

UUID `ebs@db0x.de`, unterstützt GNOME Shell 42–46.

In der Leiste erscheinen — je nach Lage — Verbrauch, Solarertrag, Akkustand
mit Lade-/Entladerichtung und -leistung, Netzeinspeisung bzw. -bezug sowie ein
Wallbox-Icon während des Ladens. Werte unter ±25 W bei Import/Export werden
ausgeblendet, um Zappeln zu vermeiden.

Das Menü zeigt zusätzlich Tageswerte (Verbrauch, Erzeugung, Einspeisung,
Bezug), optional die Erzeugung getrennt nach den beiden PV-Strings (siehe
[PV-Strings](#pv-strings)) sowie — ebenfalls abschaltbar (siehe
[Wallbox](#wallbox)) — den Wallbox-Status im Klartext und zwei Buttons
**„Laden starten“ / „Laden beenden“**. Die Buttons sind nur aktiv, wenn der
Status es zulässt (Start bei `Preparing`,
`SuspendedEVSE`, `Finishing`; Stopp bei `Charging`) und werden nach dem Klick
sofort deaktiviert, damit ein Doppelklick die Aktion nicht zweimal auslöst.
Darunter — ebenfalls nur bei eingeschalteter Wallbox — steht der Schalter
**„Laden bei geringem Akkustand beenden“** mit einem Schieberegler für die
Schwelle (10–90 %, Vorgabe 40 %). Der Regler ist nur bedienbar, solange der
Schalter an ist. Beides liegt nicht in GSettings, sondern im Backend (siehe
[Akkuwächter](#akkuwächter)): das Menü schickt Änderungen per `POST` dorthin
und holt sich den Zustand bei jedem Öffnen wieder ab — maßgeblich ist damit
immer das Backend, auch wenn dort jemand anders etwas umgestellt hat.

Gesendet wird beim **Loslassen** des Reglers (`drag-end`), nicht bei jedem
Prozent unterwegs; Mausrad und Pfeiltasten lösen kein `drag-end` aus, für
die wird kurz gesammelt. Solange gezogen wird, überschreibt auch keine
Antwort des Backends die Position unter dem Finger.

Bei geöffnetem Menü wird zusätzlich das Status-SVG des Backends geladen und
angezeigt.

Gepollt wird alle 5 Sekunden sowie bei jedem Öffnen des Menüs.

### Backend-Adresse

Die Adresse wird im Einstellungsdialog gesetzt
(`gnome-extensions prefs ebs@db0x.de` bzw. über „Erweiterungen“):

> **Backend-URL** — Basis-URL des ebs-Servers, z. B. `http://localhost:8888/`

Daraus werden alle Endpunkte abgeleitet (`/`, `image`, `wallbox/start`,
`wallbox/stop`). Die Eingabe wird beim Bestätigen geprüft — akzeptiert werden
nur absolute `http://`- bzw. `https://`-URLs mit Hostname; ein fehlendes
`/` am Ende wird ergänzt. Ungültige Eingaben werden markiert und nicht
gespeichert.

Der Vorgabewert ist **leer**: dann fragt die Erweiterung nichts ab und zeigt
in der Leiste `[keine Backend-URL konfiguriert]`.

Gespeichert wird per GSettings unter
`org.gnome.shell.extensions.ebs api-url`, alternativ also auch:

```bash
gsettings set org.gnome.shell.extensions.ebs api-url 'http://localhost:8888/'
```

Ist keine URL gesetzt oder liefert das Backend keine verwertbare Antwort,
zeigt die Leiste nur noch den Hinweistext (`[keine Backend-URL konfiguriert]`
bzw. `no data`), alle übrigen Symbole werden ausgeblendet. Ein Klick öffnet
dann direkt diesen Einstellungsdialog, statt das leere Menü aufzuklappen.

### PV-Strings

`SOLAR_A` und `SOLAR_B` sind die Einzelwerte einer auf zwei Ausrichtungen
verteilten Anlage. Bei nur einer Ausrichtung lassen sich die beiden Zeilen im
Menü über **„Einzelwerte anzeigen“** abschalten; die Bezeichnungen sind
frei wählbar (Vorgabe „Nordseite“ / „Südseite“):

```bash
gsettings set org.gnome.shell.extensions.ebs show-solar-strings false
gsettings set org.gnome.shell.extensions.ebs solar-a-label 'Garage'
gsettings set org.gnome.shell.extensions.ebs solar-b-label 'Carport'
```

Die Gesamterzeugung (`SOLAR_TOTAL`) bleibt davon unberührt.

### Wallbox

Wer keine Wallbox betreibt, blendet Statuszeile, Lade-Buttons und den
Akkuwächter im Menü sowie das Wallbox-Symbol in der Leiste über
**„Wallbox anzeigen“** aus:

```bash
gsettings set org.gnome.shell.extensions.ebs show-wallbox false
```

### Installieren

```bash
ln -s "$PWD/gnome/ebs@db0x.de" ~/.local/share/gnome-shell/extensions/ebs@db0x.de
glib-compile-schemas ~/.local/share/gnome-shell/extensions/ebs@db0x.de/schemas/
gnome-extensions enable ebs@db0x.de
```

Das Kompilieren der Schemas ist nach jeder Änderung an
`schemas/*.gschema.xml` nötig; ohne `gschemas.compiled` schlägt der Start der
Erweiterung fehl.

Unter X11 reicht danach `Alt+F2` → `r`. Unter Wayland lässt sich die laufende
Shell nicht neu starten; für die Entwicklung startet
`gnome/ebs@db0x.de/dev-session.sh` eine verschachtelte GNOME-Shell in einem
eigenen Fenster. Weil GJS ES-Module pro Prozess cacht, greifen Code-Änderungen
erst nach dem Schließen und Neustarten dieses Fensters.
