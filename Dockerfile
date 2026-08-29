# Schritt 1: Wähle ein leichtgewichtiges Base-Image mit Java
FROM eclipse-temurin:21-jdk-jammy

# Schritt 2: Google Chrome (stable) installieren – wird per Selenium headless
# gestartet, um die Monitoring-Seite (Blazor Server / SignalR) zu rendern.
# Ubuntus eigenes chromium-browser-Paket ist nur ein Snap-Wrapper und
# funktioniert im Container ohne snapd nicht, daher das offizielle .deb.
#
# chromedriver wird hier fest passend zur installierten Chrome-Version
# heruntergeladen (statt Selenium das zur Laufzeit per "Selenium Manager"
# machen zu lassen): Selenium Manager shellt dabei intern nach "cat" o.ä.
# aus, ohne den Subprozess sauber einzusammeln - bei einem Container, der
# monatelang ohne Neustart läuft und bei jeder Selbstheilung einen neuen
# ChromeDriver anlegt, sammeln sich so Zombie-Prozesse an. Mit einem fest
# über webdriver.chrome.driver (siehe ENTRYPOINT) gesetzten Pfad entfällt
# der Selenium-Manager-Aufruf zur Laufzeit komplett.
RUN apt-get update \
    && apt-get install -y --no-install-recommends \
         wget gnupg ca-certificates fonts-liberation jq unzip tini \
    && wget -q -O /tmp/chrome.deb \
         https://dl.google.com/linux/direct/google-chrome-stable_current_amd64.deb \
    && apt-get install -y --no-install-recommends /tmp/chrome.deb \
    && rm -f /tmp/chrome.deb \
    && CHROME_MAJOR=$(google-chrome --version | grep -oP '\d+' | head -1) \
    && CHROMEDRIVER_URL=$(wget -qO- "https://googlechromelabs.github.io/chrome-for-testing/latest-versions-per-milestone-with-downloads.json" \
         | jq -r ".milestones[\"$CHROME_MAJOR\"].downloads.chromedriver[] | select(.platform==\"linux64\") | .url") \
    && wget -q -O /tmp/chromedriver.zip "$CHROMEDRIVER_URL" \
    && unzip -j /tmp/chromedriver.zip "*/chromedriver" -d /usr/local/bin \
    && chmod +x /usr/local/bin/chromedriver \
    && rm -f /tmp/chromedriver.zip \
    && apt-get purge -y jq unzip \
    && apt-get autoremove -y \
    && rm -rf /var/lib/apt/lists/*

# Schritt 3: Arbeitsverzeichnis im Container definieren
WORKDIR /app

# Schritt 4: JAR-Datei in den Container kopieren
#
# Der Maven-Build erzeugt target/ebs-<version>.jar - die Wildcard erspart es,
# die Version hier mitzupflegen, und deckt zugleich das flache target/ebs.jar
# ab, das die Jenkins-Pipeline ablegt. Das vom spring-boot-maven-plugin daneben
# abgelegte ebs-<version>.jar.original endet nicht auf .jar und wird deshalb
# nicht mitgenommen. Nach einem "mvn package" ohne vorheriges "clean" koennen
# mehrere Versionen in target/ liegen; dann schlaegt das COPY fehl.
ARG JAR_FILE=target/ebs*.jar
COPY ${JAR_FILE} app.jar

# Schritt 5: Startbefehl
#
# tini läuft als PID 1 und reapt Kindprozesse, die java selbst nicht
# einsammelt: Chromes Multi-Prozess-Architektur wirft laufend kurzlebige
# Hilfsprozesse aus, deren unmittelbarer Elternprozess oft schon weg ist,
# bevor sie selbst beendet sind - ohne einen echten Init-Prozess bleiben die
# dauerhaft als Zombies an PID 1 (java) hängen, was sich über Monate ohne
# Neustart aufsummiert.
ENTRYPOINT ["tini", "--", "java", "-Dwebdriver.chrome.driver=/usr/local/bin/chromedriver", "-jar", "app.jar"]
