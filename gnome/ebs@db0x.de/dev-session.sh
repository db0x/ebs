#!/usr/bin/env bash
# Launches (or relaunches) an isolated nested GNOME Shell test session for
# extension development on Wayland.
#
# Why this exists: on Wayland, code changes to extension.js are only picked
# up by a freshly started gnome-shell process - GJS caches ES modules by
# file:// URL for the lifetime of the process, so `gnome-extensions
# disable/enable` (see dev-reload.sh) cannot force a re-import in your real,
# logged-in session. Logging out/in works but is disruptive (kills every
# running app). The supported alternative is a throwaway nested compositor:
# closing and re-running this script gives you a brand new gnome-shell
# process (and thus a fresh module cache) in a few seconds, without touching
# your real session at all.
#
# --nested is the default. GNOME 49+ retired it (it secretly depended on the
# X11 backend, which is off by default from 49 on) in favor of the Mutter
# Development Kit, `gnome-shell --devkit`, shipped in a separate package
# (e.g. `mutter-dev-bin` on Ubuntu) - used here only as a fallback if
# --nested isn't available.
# See: https://discourse.gnome.org/t/gnome-49-nested-sessions-no-longer-possible/30987
#
# Usage:
#   ./dev-session.sh
#
# Then, in a terminal *inside* the nested window that appears, run
# ./dev-reload.sh as usual after each code change; when it stops reflecting
# changes, just close the nested window and re-run this script.

set -euo pipefail

# Nested/devkit sessions otherwise default to a small dummy monitor size.
export MUTTER_DEBUG_DUMMY_MODE_SPECS="2560x1024"

if gnome-shell --help 2>&1 | grep -q -- '--nested'; then
    echo "==> Starting nested session via --nested (2560x1024)..."
    exec dbus-run-session -- gnome-shell --nested --wayland
elif gnome-shell --help 2>&1 | grep -q -- '--devkit'; then
    echo "==> --nested not available, falling back to --devkit (2560x1024)..."
    exec dbus-run-session -- gnome-shell --devkit --wayland
else
    echo "Neither --nested nor --devkit is available from this gnome-shell." >&2
    echo "Install the Mutter Development Kit package for your distro" >&2
    echo "(e.g. 'mutter-dev-bin' on Ubuntu) and try again." >&2
    exit 1
fi
