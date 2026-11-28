#!/bin/sh
# Deployt das Backend im aktuellen Verzeichnis: baut das Image neu, tauscht den
# Container und wartet, bis er wirklich antwortet.
#
# Bewusst POSIX-sh und ohne "docker compose"-Neuerungen, damit es sowohl mit
# Compose v2 als auch mit dem aelteren docker-compose v1 laeuft - v1 kennt
# "--wait" nicht, deshalb wird der Healthcheck hier selbst abgewartet.
#
# Erwartet im Verzeichnis: Dockerfile, docker-compose.yml, .env und das
# gebaute target/ebs-<version>.jar.
set -eu

CONTAINER=ebs
SERVICE=ebs
IMAGE_LABEL=org.opencontainers.image.title=ebs
HEALTH_TIMEOUT=${HEALTH_TIMEOUT:-300}

if docker compose version >/dev/null 2>&1; then
    compose() { docker compose "$@"; }
    compose_v1=false
elif command -v docker-compose >/dev/null 2>&1; then
    compose() { docker-compose "$@"; }
    compose_v1=true
else
    echo "weder 'docker compose' noch 'docker-compose' gefunden" >&2
    exit 1
fi

# Ein frueher von Hand gestarteter Container (docker run --name ebs) traegt
# keine Compose-Labels. Compose erkennt ihn deshalb nicht als seinen eigenen,
# will einen neuen anlegen und scheitert am belegten Namen. Einmalig
# einsammeln - von Compose verwaltete Container bleiben unangetastet, um die
# kuemmert sich der Block darunter.
# "docker container inspect <name>" loest exakt ueber den Namen auf - robuster
# als ein --filter mit Regex, dessen Anker sich zwischen Docker-Versionen
# unterscheiden.
if docker container inspect "$CONTAINER" >/dev/null 2>&1; then
    project=$(docker container inspect -f '{{index .Config.Labels "com.docker.compose.project"}}' "$CONTAINER" 2>/dev/null) || project=""
    case "$project" in
        ""|"<no value>")
            echo "==> entferne verwaisten Container $CONTAINER (nicht von Compose verwaltet)"
            docker rm -f "$CONTAINER" >/dev/null
            ;;
    esac
fi

# Compose v1 (1.29.2) kann einen bestehenden Container gegen eine aktuelle
# Docker Engine nicht ersetzen: es liest dabei image_config['ContainerConfig'],
# das die Engine seit API 1.44 nicht mehr liefert, und stirbt mit
# "KeyError: 'ContainerConfig'". Also raeumen wir den alten Container selbst
# weg - dann legt Compose einen neuen an, statt zu ersetzen. Die
# Einstellungs-Datenbank ueberlebt das: sie liegt per Bind Mount in ./data auf
# dem Host, und "docker rm -f" fasst weder Bind Mounts noch Volumes an.
#
# Gesucht wird ueber "compose ps -q", nicht ueber den Namen: v1 benennt den
# alten Container beim Ersetzen zuerst in "<kurze-id>_ebs" um und laesst ihn
# nach dem Absturz genau so liegen. Unter dem Namen "ebs" ist er dann nicht
# mehr zu finden - ueber die Compose-Labels aber sehr wohl, und beim naechsten
# Lauf stolpert Compose prompt erneut ueber ihn.
#
# Sauber loesen laesst sich das nur mit Compose v2 auf dem Server.
alt=""
if [ "$compose_v1" = true ]; then
    alt=$(compose ps -q "$SERVICE" 2>/dev/null) || alt=""
fi

# Baut zuerst und tauscht erst danach: der laufende Container bleibt waehrend
# des Builds unangetastet, und ein fehlgeschlagener Build laesst ihn in Ruhe.
# Unter v1 heisst das: erst bauen, dann den alten Container entfernen - das
# folgende "up --build" findet den Build fertig im Cache vor, die Downtime
# bleibt also genauso kurz wie unter v2.
if [ -n "$alt" ]; then
    echo "==> baue $CONTAINER"
    compose build

    echo "==> entferne alten Container $CONTAINER (Compose v1 kann ihn nicht ersetzen)"
    # Es koennen mehrere sein - je einer pro liegengebliebenem Versuch -,
    # deshalb ohne Quotes ueber die Zeilen iterieren.
    for id in $alt; do
        docker rm -f "$id" >/dev/null
    done
fi

echo "==> baue und starte $CONTAINER"
compose up -d --build --remove-orphans

echo "==> warte auf Healthcheck (max. ${HEALTH_TIMEOUT}s)"
waited=0
while [ "$waited" -lt "$HEALTH_TIMEOUT" ]; do
    # inspect schreibt bei fehlendem Container eine leere Zeile nach stdout,
    # deshalb der Status nicht per "|| echo" zusammensetzen.
    status=$(docker inspect -f "{{.State.Health.Status}}" "$CONTAINER" 2>/dev/null) || status=""
    [ -n "$status" ] || status=unknown
    case "$status" in
        healthy)
            echo "==> $CONTAINER ist healthy nach ${waited}s"
            docker image prune -f --filter "label=$IMAGE_LABEL" >/dev/null
            exit 0
            ;;
        unhealthy)
            echo "==> $CONTAINER ist unhealthy" >&2
            compose logs --tail=50 >&2
            exit 1
            ;;
    esac
    sleep 5
    waited=$((waited + 5))
done

echo "==> $CONTAINER wurde nicht innerhalb von ${HEALTH_TIMEOUT}s healthy (Status: $status)" >&2
compose logs --tail=50 >&2
exit 1
