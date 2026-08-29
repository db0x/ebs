# ebs — enpal.brain.snail

`ebs` macht die Live-Werte einer Enpal-Photovoltaik-Anlage (Solar, Hausakku,
Netzbezug/-einspeisung, Wallbox) in der GNOME-Shell-Leiste sichtbar — und
erlaubt es, den Ladevorgang der Wallbox von dort aus zu starten und zu
beenden.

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
jsoup aus.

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

`POST`-Aufrufe sind auf Aufrufer aus privaten Netzen beschränkt
(`LanOnlyInterceptor`, RFC-1918 + Loopback), weil sie physisch das Verhalten
des Fahrzeugs ändern. `GET` bleibt offen.

### Konfiguration

`src/main/resources/application.yml`:

```yaml
server:
  port: 8888
ebs:
  source: http://localhost                  # Basis-URL der Enpal-Seite im LAN
```

Überschreibbar per `--ebs.source=…` bzw. `EBS_SOURCE`. Konfiguriert wird nur
die Basis-URL; die Pfade `/deviceMessages` und `/wallbox` hängt die jeweilige
Domäne selbst an.

### Bauen und starten

```bash
mvn clean package                    # erzeugt target/ebs-<version>.jar
docker compose up -d --build         # holt das Jar aus target/
```

`docker-compose.yml` reicht die Basis-URL als `EBS_SOURCE` durch — entweder
direkt in der Datei, per `.env` daneben oder beim Start:

```bash
EBS_SOURCE=http://localhost docker compose up -d
```

Ohne Compose geht es genauso zu Fuß:

```bash
docker build -t ebs .
docker run -d --name ebs -p 8888:8888 --restart unless-stopped \
  -e EBS_SOURCE=http://localhost ebs
```

Lokal ohne Container geht auch `mvn spring-boot:run` — dann muss Chrome
und ein passender ChromeDriver auf dem Rechner vorhanden sein.

### Konfiguration per `.env`

`docker compose` liest eine `.env` neben der Compose-Datei. Vorlage ist
`.env.example`:

```bash
cp .env.example .env      # EBS_SOURCE und EBS_PORT anpassen
```

`EBS_SOURCE` ist Pflicht — fehlt sie, bricht Compose mit einer Meldung ab,
statt den Container mit falscher Adresse zu starten. Variablen aus der
aufrufenden Shell haben Vorrang vor der `.env`. Die `.env` selbst ist
`.gitignore`d, sie gehört auf den jeweiligen Rechner, nicht ins Repository.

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

Wer keine Wallbox betreibt, blendet Statuszeile und Lade-Buttons im Menü sowie
das Wallbox-Symbol in der Leiste über **„Wallbox anzeigen“** aus:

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
