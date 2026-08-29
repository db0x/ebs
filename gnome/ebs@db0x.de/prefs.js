import Adw from 'gi://Adw';
import Gio from 'gi://Gio';
import GLib from 'gi://GLib';
import GObject from 'gi://GObject';
import Gtk from 'gi://Gtk';

import { ExtensionPreferences } from 'resource:///org/gnome/Shell/Extensions/js/extensions/prefs.js';

/**
 * Gibt null zurück, wenn der Text als Backend-URL taugt, sonst die
 * Fehlermeldung. Leer ist gültig und bedeutet "nicht konfiguriert".
 */
function validateApiUrl(text) {
    if (text.trim() === '')
        return null;

    let uri;
    try {
        uri = GLib.Uri.parse(text.trim(), GLib.UriFlags.NONE);
    } catch (e) {
        return 'Keine gültige URL.';
    }

    const scheme = uri.get_scheme();
    if (scheme !== 'http' && scheme !== 'https')
        return 'Die URL muss mit http:// oder https:// beginnen.';

    if (!uri.get_host())
        return 'Der URL fehlt ein Hostname.';

    return null;
}

/**
 * Speichert immer mit genau einem abschließenden "/", damit die Erweiterung
 * die Endpunkte einfach anhängen kann.
 */
function normalizeApiUrl(text) {
    const trimmed = text.trim();
    if (trimmed === '')
        return '';
    return trimmed.endsWith('/') ? trimmed : `${trimmed}/`;
}

export default class EbsPreferences extends ExtensionPreferences {

    fillPreferencesWindow(window) {
        const settings = this.getSettings();

        // Die vorgegebene Höhe reicht für die drei Gruppen nicht, dann landet
        // der Schließen-Button unterhalb der Kante. Der Inhalt misst bei
        // Standardschrift rund 700 px inkl. Headerbar, der Rest ist Reserve
        // für größere Schriftgrade. GNOME 45/46 liefert hier ein
        // Adw.PreferencesWindow (GtkWindow), ab 47 einen Adw.Dialog.
        if (typeof window.set_default_size === 'function')
            window.set_default_size(600, 780);
        else
            Object.assign(window, { content_width: 600, content_height: 780 });

        const page = new Adw.PreferencesPage();
        const group = new Adw.PreferencesGroup({
            title: 'Backend',
            description: 'Basis-URL des ebs-Servers, z. B. http://localhost:8888/. ' +
                'Status, Status-SVG und Wallbox-Aktionen werden davon abgeleitet. ' +
                'Leer lassen, um die Abfrage abzuschalten.',
        });

        const row = new Adw.EntryRow({
            title: 'Backend-URL',
            text: settings.get_string('api-url'),
            show_apply_button: true,
        });

        const error = new Gtk.Label({
            xalign: 0,
            wrap: true,
            visible: false,
            margin_top: 6,
            css_classes: ['error', 'caption'],
        });

        // Live-Rückmeldung beim Tippen; gespeichert wird erst beim Bestätigen
        // (Enter bzw. Haken) und nur, wenn die URL gültig ist.
        const showValidation = () => {
            const message = validateApiUrl(row.text);
            error.label = message ?? '';
            error.visible = message !== null;
            if (message)
                row.add_css_class('error');
            else
                row.remove_css_class('error');
            return message;
        };

        // Übernimmt den eingetippten Wert, sofern er gültig ist. Gibt zurück,
        // ob gespeichert wurde.
        const applyUrl = () => {
            if (showValidation())
                return false;
            settings.set_string('api-url', normalizeApiUrl(row.text));
            row.text = settings.get_string('api-url');
            return true;
        };

        row.connect('notify::text', showValidation);
        row.connect('apply', applyUrl);

        group.add(row);
        group.add(error);
        page.add(group);

        page.add(this._buildSolarGroup(settings));
        page.add(this._buildWallboxGroup(settings));

        // Der Dialog wird auch aus dem Panel heraus geöffnet (Klick auf das
        // Symbol, solange keine URL bzw. keine Daten da sind), deshalb ein
        // sichtbarer Weg wieder heraus. Eine noch nicht bestätigte, gültige
        // Eingabe wird dabei mit gespeichert, damit sie nicht verloren geht.
        const closeButton = new Gtk.Button({
            label: 'Schließen',
            halign: Gtk.Align.END,
            css_classes: ['suggested-action', 'pill'],
        });
        closeButton.connect('clicked', () => {
            applyUrl();
            window.close();
        });

        const actions = new Adw.PreferencesGroup({ margin_top: 12 });
        actions.add(closeButton);
        page.add(actions);

        window.add(page);
    }

    /**
     * SOLAR_A und SOLAR_B sind die Einzelwerte einer auf zwei Ausrichtungen
     * verteilten Anlage. Wer nur einen String hat, blendet die beiden Zeilen
     * hier aus; die Bezeichnungen sind frei wählbar (hier z. B. Nord-/Südseite).
     */
    _buildSolarGroup(settings) {
        const group = new Adw.PreferencesGroup({
            title: 'PV-Strings',
            description: 'Erzeugung getrennt nach den beiden Einzelsträngen ' +
                '(SOLAR_A und SOLAR_B) im Menü anzeigen. Bei einer Anlage mit ' +
                'nur einer Ausrichtung abschalten.',
        });

        const enabled = new Adw.SwitchRow({
            title: 'Einzelwerte anzeigen',
        });
        settings.bind('show-solar-strings', enabled, 'active', Gio.SettingsBindFlags.DEFAULT);
        group.add(enabled);

        for (const [key, title] of [
            ['solar-a-label', 'Bezeichnung SOLAR_A'],
            ['solar-b-label', 'Bezeichnung SOLAR_B'],
        ]) {
            const labelRow = new Adw.EntryRow({ title });
            settings.bind(key, labelRow, 'text', Gio.SettingsBindFlags.DEFAULT);
            enabled.bind_property('active', labelRow, 'sensitive',
                GObject.BindingFlags.SYNC_CREATE);
            group.add(labelRow);
        }

        return group;
    }

    /**
     * Ohne Wallbox sind Statuszeile und Lade-Buttons im Menü nur Ballast.
     */
    _buildWallboxGroup(settings) {
        const group = new Adw.PreferencesGroup({
            title: 'Wallbox',
            description: 'Wallbox-Status und die Buttons „Laden starten" / ' +
                '„Laden beenden" im Menü sowie das Wallbox-Symbol in der ' +
                'Leiste anzeigen.',
        });

        const enabled = new Adw.SwitchRow({ title: 'Wallbox anzeigen' });
        settings.bind('show-wallbox', enabled, 'active', Gio.SettingsBindFlags.DEFAULT);
        group.add(enabled);

        return group;
    }
}
