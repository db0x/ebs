import St from 'gi://St';
import Gio from 'gi://Gio';
import GLib from 'gi://GLib';
import Clutter from 'gi://Clutter';
import GObject from 'gi://GObject';
import Soup from 'gi://Soup';

import { Extension } from 'resource:///org/gnome/shell/extensions/extension.js';
import * as Main from 'resource:///org/gnome/shell/ui/main.js';
import * as PanelMenu from 'resource:///org/gnome/shell/ui/panelMenu.js';
import * as PopupMenu from 'resource:///org/gnome/shell/ui/popupMenu.js';
import * as Slider from 'resource:///org/gnome/shell/ui/slider.js';

const Mainloop = imports.mainloop;
const NO_URL_TEXT = '[keine Backend-URL konfiguriert]';
const NO_DATA_TEXT = 'no data';
const SOLAR_A_FALLBACK = 'String A';
const SOLAR_B_FALLBACK = 'String B';

// Grenzen des Akkuwächters; identisch zu denen, die das Backend annimmt.
const CHARGE_GUARD_MIN_PERCENT = 10;
const CHARGE_GUARD_MAX_PERCENT = 90;
const CHARGE_GUARD_DEFAULT_PERCENT = 40;

// Mausrad und Pfeiltasten ändern den Regler ohne Ziehen, feuern dabei aber
// in schneller Folge. Für sie wird kurz gesammelt und erst danach gesendet;
// beim Ziehen mit der Maus übernimmt das drag-end (siehe unten).
const CHARGE_GUARD_PUSH_DELAY_MS = 400;

let session = new Soup.Session();

// === Hilfsfunktionen ===

function createIcon(gicon, size = 18, style = 'system-status-icon') {
    return new St.Icon({ gicon, icon_size: size, style_class: style });
}

function createLabel(text = '') {
    const lbl = new St.Label({
        y_align: Clutter.ActorAlign.CENTER,
        y_expand: true,
    });
    lbl.set_text(text);
    return lbl;
}

function formatPowerValue(value) {
    let unit = " W";
    if (Math.abs(value) >= 1000) {
        unit = " kW";
        value = (value / 1000).toFixed(1);
    } else {
        value = value.toFixed(0);
    }
    return `${value}${unit}`;
}

function formatPowerValueDay(value) {
    let unit = " kWh";
    return `${value}${unit}`;
}

// Der Slider rechnet in 0..1, die Schwelle in Prozent.
function sliderValueFromPercent(percent) {
    return (percent - CHARGE_GUARD_MIN_PERCENT) / (CHARGE_GUARD_MAX_PERCENT - CHARGE_GUARD_MIN_PERCENT);
}

function percentFromSliderValue(value) {
    const span = CHARGE_GUARD_MAX_PERCENT - CHARGE_GUARD_MIN_PERCENT;
    return Math.round(CHARGE_GUARD_MIN_PERCENT + value * span);
}

function clampPercent(percent) {
    if (!Number.isFinite(percent))
        return CHARGE_GUARD_DEFAULT_PERCENT;
    return Math.min(CHARGE_GUARD_MAX_PERCENT, Math.max(CHARGE_GUARD_MIN_PERCENT, Math.round(percent)));
}

const WALLBOX_STATUS_LABELS = {
    'Available': 'kein Fahrzeug angeschlossen',
    'Preparing': 'Fahrzeug angeschlossen, Start folgt',
    'Charging': 'lädt',
    'SuspendedEV': 'Fahrzeug fertig geladen',
    'SuspendedEVSE': 'pausiert (Ladestation)',
    'Finishing': 'Ladevorgang endet',
    'Reserved': 'reserviert',
    'Unavailable': 'nicht verfügbar',
    'Faulted': 'Störung',
};

function formatWallboxStatus(status) {
    if (!status) return 'unbekannt';
    return WALLBOX_STATUS_LABELS[status] ?? status;
}

// Fahrzeug ist angeschlossen, lädt aber (noch) nicht und könnte gestartet werden.
// SuspendedEV ausgenommen: das pausiert vom Fahrzeug selbst (idR voll geladen).
const WALLBOX_CAR_CONNECTED_NOT_CHARGING_STATUSES = ['Preparing', 'SuspendedEVSE', 'Finishing'];

// Ein PopupSwitchMenuItem schließt beim Klick sonst das Menü - hier wäre
// direkt danach der Regler darunter nicht mehr erreichbar, also bleibt das
// Menü offen und es wird nur umgeschaltet.
const ChargeGuardSwitchItem = GObject.registerClass(
class ChargeGuardSwitchItem extends PopupMenu.PopupSwitchMenuItem {

    activate(_event) {
        this.toggle();
    }
});

// Eigene Zeile für die Schwelle des Akkuwächters: nicht aktivierbar (ein
// Klick soll das Menü nicht schließen), Tastendrücke gehen an den Slider,
// damit er sich auch mit den Pfeiltasten bedienen lässt.
const ChargeGuardLevelItem = GObject.registerClass(
class ChargeGuardLevelItem extends PopupMenu.PopupBaseMenuItem {

    _init() {
        super._init({ activate: false });

        this.valueLabel = createLabel('');
        // Feste Mindestbreite, sonst wandert der Slider beim Ziehen mit der
        // Textbreite hin und her.
        this.valueLabel.set_style('min-width: 8em;');
        this.add_child(this.valueLabel);

        this.slider = new Slider.Slider(0);
        this.slider.x_expand = true;
        this.add_child(this.slider);
    }

    vfunc_key_press_event(event) {
        return this.slider.vfunc_key_press_event(event);
    }
});

// Ohne Backend-URL oder ohne Daten vom Backend hat das Menü keine sinnvollen
// Inhalte. Ein Klick öffnet dann direkt die Einstellungen, statt das leere
// Menü aufzuklappen.
const EbsIndicator = GObject.registerClass(
class EbsIndicator extends PanelMenu.Button {

    _init(extension) {
        super._init(0.0, extension.metadata.name, false);
        this._extension = extension;
    }

    vfunc_event(event) {
        const type = event.type();
        const isClick = type === Clutter.EventType.BUTTON_PRESS ||
                        type === Clutter.EventType.TOUCH_BEGIN;

        if (isClick && this._extension._degraded) {
            this._extension.openPreferences();
            return Clutter.EVENT_STOP;
        }

        return super.vfunc_event(event);
    }
});

export default class Ebs extends Extension {

    enable() {
        cleanupOldTempSVGs();

        this._settings = this.getSettings();
        this._apiUrl = this._settings.get_string('api-url');
        this._degraded = !this._apiUrl;
        this._readDisplaySettings();

        this._settingsChangedIds = [
            this._settings.connect('changed::api-url', () => {
                this._apiUrl = this._settings.get_string('api-url');
                if (!this._apiUrl)
                    this._setDegraded(NO_URL_TEXT);
                pollApi(this);
            }),
        ];

        const displayKeys = [
            'show-solar-strings', 'solar-a-label', 'solar-b-label', 'show-wallbox',
        ];
        for (const key of displayKeys) {
            this._settingsChangedIds.push(this._settings.connect(`changed::${key}`, () => {
                this._readDisplaySettings();
                this._applyDisplaySettings();
                pollApi(this);
            }));
        }

        this._indicator = new EbsIndicator(this);
        this._menuStatus = false;

        // Der Akkuwächter lebt im Backend und ist dort absichtlich nicht
        // persistent; das Menü spiegelt nur dessen Zustand, deshalb gibt es
        // dafür keinen GSettings-Schlüssel.
        this._chargeGuardEnabled = false;
        this._chargeGuardPercent = CHARGE_GUARD_DEFAULT_PERCENT;
        this._chargeGuardPending = false;   // eigene Änderung noch nicht bestätigt
        this._chargeGuardApplying = false;  // Backend-Zustand wird gerade gesetzt
        this._chargeGuardDragging = false;  // Regler wird gerade gezogen
        this._chargeGuardPushId = null;

        this._initIcons();
        const wrapper = this._buildPanelIcons();
        this._createMenuItems();
        this._applyDisplaySettings();

        if (this._degraded)
            this._setDegraded(NO_URL_TEXT);

        this._indicator.menu.connect('open-state-changed', (_, isOpen) => {
            this._menuStatus = isOpen;
            // Schließt das Menü mitten im Ziehen, kommt kein drag-end mehr -
            // ohne das hier bliebe das Flag stehen und der Regler würde sich
            // nie wieder mit dem Backend abgleichen.
            if (!isOpen)
                this._chargeGuardDragging = false;
            pollApi(this);
        });

        this._indicator.add_child(wrapper);

        // Verzögerter Start
        this._panelTimeoutId = GLib.timeout_add(GLib.PRIORITY_DEFAULT, 3500, () => {
            Main.panel.addToStatusArea(this.uuid, this._indicator, 0, 'right');
            this._panelTimeoutId = null;
            return GLib.SOURCE_REMOVE;
        });

        // Regelmäßige Updates
        this._pollTimeoutId = GLib.timeout_add_seconds(GLib.PRIORITY_DEFAULT, 5, () => {
            pollApi(this);
            return GLib.SOURCE_CONTINUE;
        });
    }

    disable() {
        if (this._panelTimeoutId) {
            GLib.Source.remove(this._panelTimeoutId);
            this._panelTimeoutId = null;
        }
        if (this._pollTimeoutId) {
            GLib.Source.remove(this._pollTimeoutId);
            this._pollTimeoutId = null;
        }
        if (this._chargeGuardPushId) {
            GLib.Source.remove(this._chargeGuardPushId);
            this._chargeGuardPushId = null;
        }
        for (const id of this._settingsChangedIds ?? [])
            this._settings?.disconnect(id);
        this._settingsChangedIds = null;
        this._settings = null;
        this._apiUrl = '';

        this._indicator?.destroy();
        this._indicator = null;
    }

    _readDisplaySettings() {
        this._showSolarStrings = this._settings.get_boolean('show-solar-strings');
        this._solarALabel = this._settings.get_string('solar-a-label').trim() || SOLAR_A_FALLBACK;
        this._solarBLabel = this._settings.get_string('solar-b-label').trim() || SOLAR_B_FALLBACK;
        this._showWallbox = this._settings.get_boolean('show-wallbox');
    }

    /**
     * Blendet die Teile aus, die nicht zu jeder Anlage passen: die Einzelwerte
     * der beiden PV-Strings und alles zur Wallbox. Das Wallbox-Symbol in der
     * Leiste hängt zusätzlich am Ladestatus (siehe updateFromJson).
     */
    _applyDisplaySettings() {
        this.menuItemProductionA.visible = this._showSolarStrings;
        this.menuItemProductionB.visible = this._showSolarStrings;

        this.menuItemWallboxSeparator.visible = this._showWallbox;
        this.menuItemWallbox.visible = this._showWallbox;
        this.menuItemWallboxActions.visible = this._showWallbox;
        this.menuItemChargeGuard.visible = this._showWallbox;
        this.menuItemChargeGuardLevel.visible = this._showWallbox;
        if (!this._showWallbox)
            this._iconWallbox.hide();
    }

    _panelIcons() {
        return [
            this._iconPower, this._iconPanel, this._iconBattery,
            this._iconBatteryCharge, this._iconBatteryDischarge,
            this._iconExport, this._iconImport, this._iconWallbox,
        ];
    }

    /**
     * Fehlt die URL oder liefert das Backend nichts Brauchbares, bleibt im
     * Panel nur der Hinweistext stehen; ein offenes Menü wird geschlossen und
     * ein Klick öffnet ab jetzt die Einstellungen (siehe EbsIndicator).
     */
    _setDegraded(text) {
        this._degraded = true;

        for (const icon of this._panelIcons())
            icon.hide();
        for (const label of [this._labelPanel, this._labelBattery,
                             this._labelChargeDischarge, this._labelImportExport])
            label.set_text('');

        this._labelPower.set_text(text);
        this._indicator?.menu.close();
    }

    _clearDegraded() {
        this._degraded = false;
        this._iconPower.show();
    }

    /**
     * Endpunkt unterhalb der konfigurierten Basis-URL, oder null, wenn keine
     * konfiguriert ist. Die Prefs speichern immer mit abschließendem "/",
     * ein von Hand gesetzter dconf-Wert aber nicht zwingend.
     */
    _endpoint(path = '') {
        if (!this._apiUrl)
            return null;
        const base = this._apiUrl.endsWith('/') ? this._apiUrl : `${this._apiUrl}/`;
        return base + path;
    }

    _initIcons() {
        const iconPath = this.path + '/icons/';
        this.icons = {
            power: Gio.icon_new_for_string(iconPath + 'power.svg'),
            panel: Gio.icon_new_for_string(iconPath + 'panel.svg'),
            battery: Gio.icon_new_for_string(iconPath + 'battery.svg'),
            charge: Gio.icon_new_for_string(iconPath + 'battery-plus.svg'),
            discharge: Gio.icon_new_for_string(iconPath + 'battery-minus.svg'),
            export: Gio.icon_new_for_string(iconPath + 'export.svg'),
            import: Gio.icon_new_for_string(iconPath + 'import.svg'),
            blank: Gio.icon_new_for_string(iconPath + 'blank.svg'),
            calendar: Gio.icon_new_for_string(iconPath + 'calendar.svg'),
            wallbox: Gio.icon_new_for_string(iconPath + 'wallbox.svg'),
        };
    }

    _buildPanelIcons() {
        const wrapper = new St.BoxLayout({ y_expand: true, style_class: 'panel-status-menu-box' });

        this._iconPower = createIcon(this.icons.power);
        this._labelPower = createLabel("");
        wrapper.add_child(this._iconPower);
        wrapper.add_child(this._labelPower);

        this._iconPanel = createIcon(this.icons.panel);
        this._labelPanel = createLabel("");
        wrapper.add_child(this._iconPanel);
        wrapper.add_child(this._labelPanel);
        this._iconPanel.hide();

        this._iconBattery = createIcon(this.icons.battery);
        this._labelBattery = createLabel("");
        wrapper.add_child(this._iconBattery);
        wrapper.add_child(this._labelBattery);
        this._iconBattery.hide();

        this._iconBatteryCharge = createIcon(this.icons.charge);
        this._iconBatteryDischarge = createIcon(this.icons.discharge);
        wrapper.add_child(this._iconBatteryCharge);
        wrapper.add_child(this._iconBatteryDischarge);
        this._iconBatteryCharge.hide();
        this._iconBatteryDischarge.hide();

        this._labelChargeDischarge = createLabel("");
        wrapper.add_child(this._labelChargeDischarge);

        this._iconExport = createIcon(this.icons.export);
        this._iconImport = createIcon(this.icons.import);
        wrapper.add_child(this._iconExport);
        wrapper.add_child(this._iconImport);
        this._iconExport.hide();
        this._iconImport.hide();

        this._labelImportExport = createLabel("");
        wrapper.add_child(this._labelImportExport);

        this._iconWallbox = createIcon(this.icons.wallbox);
        wrapper.add_child(this._iconWallbox);
        this._iconWallbox.hide();

        return wrapper;
    }

    _createMenuItems() {
        const menu = this._indicator.menu;

        this.menuItemSVG = new PopupMenu.PopupMenuItem('');
        this.svg = createIcon(this.icons.power, 256, 'popup-menu-icon');
        this.menuItemSVG.insert_child_at_index(this.svg, 0);
        this.menuItemSVG.hide();
        menu.addMenuItem(this.menuItemSVG);

        this.menuItemPower = new PopupMenu.PopupMenuItem('');
        this.menuItemPower.insert_child_at_index(createIcon(this.icons.power, 18, 'popup-menu-icon'), 0);
        menu.addMenuItem(this.menuItemPower);

        this.menuItemPowerDay = new PopupMenu.PopupMenuItem('');
        this.menuItemPowerDay.insert_child_at_index(createIcon(this.icons.blank, 18, 'popup-menu-icon'), 0);
        //this.menuItemPowerDay.insert_child_at_index(createIcon(this.icons.calendar, 18, 'popup-menu-icon'), 1);
        menu.addMenuItem(this.menuItemPowerDay);

        this.menuItemObtain = new PopupMenu.PopupMenuItem('');
        this.menuItemObtain.insert_child_at_index(createIcon(this.icons.import, 18, 'popup-menu-icon'), 0);
        menu.addMenuItem(this.menuItemObtain);

        this.menuItemInject = new PopupMenu.PopupMenuItem('');
        this.menuItemInject.insert_child_at_index(createIcon(this.icons.export, 18, 'popup-menu-icon'), 0);
        menu.addMenuItem(this.menuItemInject);

        this.menuItemProduction = new PopupMenu.PopupMenuItem('');
        this.menuItemProduction.insert_child_at_index(createIcon(this.icons.panel, 18, 'popup-menu-icon'), 0);
        menu.addMenuItem(this.menuItemProduction);

        this.menuItemProductionA = new PopupMenu.PopupMenuItem('');
        this.menuItemProductionA.insert_child_at_index(createIcon(this.icons.blank, 18, 'popup-menu-icon'), 0);
        menu.addMenuItem(this.menuItemProductionA);

        this.menuItemProductionB = new PopupMenu.PopupMenuItem('');
        this.menuItemProductionB.insert_child_at_index(createIcon(this.icons.blank, 18, 'popup-menu-icon'), 0);
        menu.addMenuItem(this.menuItemProductionB);

        this.menuItemProductionDay = new PopupMenu.PopupMenuItem('');
        this.menuItemProductionDay.insert_child_at_index(createIcon(this.icons.blank, 18, 'popup-menu-icon'), 0);
        menu.addMenuItem(this.menuItemProductionDay);

        this.menuItemBattery = new PopupMenu.PopupMenuItem('');
        this.menuItemBattery.insert_child_at_index(createIcon(this.icons.battery, 18, 'popup-menu-icon'), 0);
        menu.addMenuItem(this.menuItemBattery);

        this.menuItemWallboxSeparator = new PopupMenu.PopupSeparatorMenuItem();
        menu.addMenuItem(this.menuItemWallboxSeparator);

        this.menuItemWallbox = new PopupMenu.PopupMenuItem('');
        this.menuItemWallbox.insert_child_at_index(createIcon(this.icons.wallbox, 18, 'popup-menu-icon'), 0);
        menu.addMenuItem(this.menuItemWallbox);

        this.menuItemWallboxActions = new PopupMenu.PopupBaseMenuItem({ reactive: false, can_focus: false });
        const wallboxActionsBox = new St.BoxLayout({ x_expand: true, style: 'spacing: 6px;' });

        this.buttonStartCharging = new St.Button({
            label: 'Laden starten',
            style_class: 'button',
            x_expand: true,
            can_focus: true,
        });
        this.buttonStopCharging = new St.Button({
            label: 'Laden beenden',
            style_class: 'button',
            x_expand: true,
            can_focus: true,
        });

        wallboxActionsBox.add_child(this.buttonStartCharging);
        wallboxActionsBox.add_child(this.buttonStopCharging);
        this.menuItemWallboxActions.add_child(wallboxActionsBox);
        menu.addMenuItem(this.menuItemWallboxActions);

        this.buttonStartCharging.connect('clicked', () => this._triggerWallboxAction('start', this.buttonStartCharging));
        this.buttonStopCharging.connect('clicked', () => this._triggerWallboxAction('stop', this.buttonStopCharging));

        this._createChargeGuardItems(menu);
    }

    /**
     * Schalter und Schwelle des Akkuwächters: beendet einen laufenden
     * Ladevorgang, sobald der Hausakku unter die eingestellte Marke fällt.
     * Geprüft wird im Backend, hier wird nur ein- bzw. umgestellt.
     */
    _createChargeGuardItems(menu) {
        this.menuItemChargeGuard = new ChargeGuardSwitchItem(
            'Laden bei geringem Akkustand beenden', this._chargeGuardEnabled);
        menu.addMenuItem(this.menuItemChargeGuard);

        this.menuItemChargeGuardLevel = new ChargeGuardLevelItem();
        this.menuItemChargeGuardLevel.slider.value = sliderValueFromPercent(this._chargeGuardPercent);
        menu.addMenuItem(this.menuItemChargeGuardLevel);

        // setToggleState() feuert kein 'toggled', das Übernehmen des
        // Backend-Zustands löst hier also kein POST aus.
        this.menuItemChargeGuard.connect('toggled', (_item, state) => {
            this._chargeGuardEnabled = state;
            this._applyChargeGuardSensitivity();
            this._pushChargeGuardNow();
        });

        // Der Slider feuert notify::value bei jeder Mausbewegung. Während
        // eines Ziehens wird deshalb nur das Label nachgezogen und erst beim
        // Loslassen gesendet - sonst ginge Prozent für Prozent ein POST
        // heraus. Rad und Pfeiltasten lösen kein drag-end aus (so steht es
        // in der slider.js der Shell), für die bleibt es beim Sammeln.
        const slider = this.menuItemChargeGuardLevel.slider;

        slider.connect('drag-begin', () => {
            this._chargeGuardDragging = true;
        });

        slider.connect('drag-end', () => {
            this._chargeGuardDragging = false;
            this._pushChargeGuardNow();
        });

        slider.connect('notify::value', () => {
            this._chargeGuardPercent = percentFromSliderValue(slider.value);
            this._updateChargeGuardLabel();
            if (this._chargeGuardApplying || this._chargeGuardDragging)
                return;
            this._scheduleChargeGuardPush();
        });

        this._updateChargeGuardLabel();
        this._applyChargeGuardSensitivity();
    }

    _updateChargeGuardLabel() {
        this.menuItemChargeGuardLevel.valueLabel.set_text(`Schwelle: ${this._chargeGuardPercent} %`);
    }

    // Die Schwelle ist nur einstellbar, solange der Wächter überhaupt läuft.
    _applyChargeGuardSensitivity() {
        const enabled = this._chargeGuardEnabled;
        this.menuItemChargeGuardLevel.setSensitive(enabled);
        this.menuItemChargeGuardLevel.slider.reactive = enabled;
        this.menuItemChargeGuardLevel.slider.can_focus = enabled;
        this.menuItemChargeGuardLevel.opacity = enabled ? 255 : 100;
    }

    /**
     * Solange der Nutzer selbst am Regler ist oder eine eigene Änderung noch
     * nicht bestätigt wurde, darf keine Antwort des Backends dazwischenfunken
     * und den Regler unter dem Finger zurückspringen lassen.
     */
    _chargeGuardBusy() {
        return this._chargeGuardDragging ||
               this._chargeGuardPending ||
               this._chargeGuardPushId !== null;
    }

    /**
     * Übernimmt den vom Backend gemeldeten Zustand - außer es liegt gerade
     * eine eigene Änderung an, die sonst von einer älteren Antwort wieder
     * überschrieben würde.
     */
    _applyChargeGuard(json) {
        if (this._chargeGuardBusy())
            return;

        this._chargeGuardEnabled = !!json.enabled;
        this._chargeGuardPercent = clampPercent(json.thresholdPercent);

        this._chargeGuardApplying = true;
        try {
            this.menuItemChargeGuard.setToggleState(this._chargeGuardEnabled);
            this.menuItemChargeGuardLevel.slider.value = sliderValueFromPercent(this._chargeGuardPercent);
        } finally {
            this._chargeGuardApplying = false;
        }

        this._updateChargeGuardLabel();
        this._applyChargeGuardSensitivity();
    }

    /**
     * Schickt ohne Umweg über den Sammel-Timer - für die Ereignisse, die für
     * sich schon eine abgeschlossene Änderung sind: das Loslassen des
     * Reglers und das Umlegen des Schalters.
     */
    _pushChargeGuardNow() {
        if (this._chargeGuardPushId) {
            GLib.Source.remove(this._chargeGuardPushId);
            this._chargeGuardPushId = null;
        }
        this._chargeGuardPending = true;
        this._pushChargeGuard();
    }

    // Sammelt die vielen Zwischenwerte von Rad und Pfeiltasten ein und
    // schickt nur den letzten.
    _scheduleChargeGuardPush() {
        this._chargeGuardPending = true;
        if (this._chargeGuardPushId)
            GLib.Source.remove(this._chargeGuardPushId);

        this._chargeGuardPushId = GLib.timeout_add(GLib.PRIORITY_DEFAULT, CHARGE_GUARD_PUSH_DELAY_MS, () => {
            this._chargeGuardPushId = null;
            this._pushChargeGuard();
            return GLib.SOURCE_REMOVE;
        });
    }

    _pushChargeGuard() {
        const url = this._endpoint('wallbox/charge-guard');
        if (!url) {
            this._chargeGuardPending = false;
            return;
        }

        const request = Soup.Message.new('POST', url);
        const payload = JSON.stringify({
            enabled: this._chargeGuardEnabled,
            thresholdPercent: this._chargeGuardPercent,
        });
        request.set_request_body_from_bytes('application/json',
            new GLib.Bytes(new TextEncoder().encode(payload)));

        session.send_and_read_async(request, GLib.PRIORITY_DEFAULT, null, (session, result) => {
            this._chargeGuardPending = false;
            try {
                session.send_and_read_finish(result);
                if (request.get_status() >= 400)
                    logError(new Error(`charge guard update failed: HTTP ${request.get_status()}`));
            } catch (e) {
                logError(e);
            }
        });
    }

    /**
     * Schalter und Schwelle sind nur im offenen Menü zu sehen - und nur dann
     * muss der Zustand des Backends nachgezogen werden (etwa nachdem es neu
     * gestartet ist und wieder auf den Vorgaben steht).
     */
    updateChargeGuardIfOpen() {
        if (!this._menuStatus || !this._showWallbox) return;
        if (this._chargeGuardBusy()) return;

        const url = this._endpoint('wallbox/charge-guard');
        if (!url) return;

        const request = Soup.Message.new('GET', url);
        session.send_and_read_async(request, GLib.PRIORITY_DEFAULT, null, (session, result) => {
            if (!this._indicator)
                return;
            try {
                const bytes = session.send_and_read_finish(result);
                // Ein Backend ohne diesen Endpunkt (ältere Version) antwortet
                // mit 404; dann bleibt die Anzeige einfach auf den Vorgaben
                // stehen, statt das Journal alle 5 s vollzuschreiben.
                if (request.get_status() !== 200)
                    return;
                this._applyChargeGuard(JSON.parse(imports.byteArray.toString(bytes.get_data())));
            } catch (e) {
                logError(e);
            }
        });
    }

    _setButtonEnabled(button, enabled) {
        button.reactive = enabled;
        button.can_focus = enabled;
        button.opacity = enabled ? 255 : 100;
    }

    // Disable immediately to prevent a double click firing the action twice;
    // the real enabled/disabled state gets restored by the next poll once
    // the backend reports the wallbox's actual (possibly unchanged) status.
    _triggerWallboxAction(action, button) {
        this._setButtonEnabled(button, false);

        const url = this._endpoint(`wallbox/${action}`);
        if (!url)
            return;

        const request = Soup.Message.new('POST', url);
        session.send_and_read_async(request, GLib.PRIORITY_DEFAULT, null, (session, result) => {
            try {
                session.send_and_read_finish(result);
                if (request.get_status() >= 400) {
                    logError(new Error(`wallbox ${action} failed: HTTP ${request.get_status()}`));
                }
            } catch (e) {
                logError(e);
            }
            pollApi(this);
        });
    }

    updateFromJson(json) {
        const sensors = json.sensorValues;

        this._clearDegraded();

        // Power consumption
        const power = sensors.POWER_CONSUMPTION.value;
        const powerDay = sensors.POWER_CONSUMPTION_TOTAL_DAY.value;
        const importDay = sensors.POWER_IMPORT_TOTAL_DAY.value;
        const exportDay = sensors.POWER_EXPORT_TOTAL_DAY.value;
        
        this._labelPower.set_text(formatPowerValue(power));
        this.menuItemPower.label.text = `Verbrauch: ${formatPowerValue(power)}`;
        this.menuItemPowerDay.label.text = `Verbrauch heute: ${formatPowerValueDay(powerDay)}`;

        // Panel power
        const panel = sensors.SOLAR_TOTAL.value;
        const panelA = sensors.SOLAR_A.value;
        const panelB = sensors.SOLAR_B.value;
        const panelDay = sensors.PRODUCTION_TOTAL_DAY.value;
        if (panel > 0) {
            this._iconPanel.show();
            this._labelPanel.set_text(formatPowerValue(panel));
            this.menuItemProduction.label.text = "Stromerzeugung " + formatPowerValue(panel);
            this.menuItemProductionA.label.text = `${this._solarALabel} ${formatPowerValue(panelA)}`;
            this.menuItemProductionB.label.text = `${this._solarBLabel} ${formatPowerValue(panelB)}`;
        } else {
            this._iconPanel.hide();
            this._labelPanel.set_text("");
            this.menuItemProduction.label.text = "Keine Stromerzeugung durch solar";
            this.menuItemProductionA.label.text = `${this._solarALabel} erzeugt keinen Strom`;
            this.menuItemProductionB.label.text = `${this._solarBLabel} erzeugt keinen Strom`;
        }

        this.menuItemProductionDay.label.text = `Stromerzeugung heute: ${formatPowerValueDay(panelDay)}`;
        
        this.menuItemInject.label.text = `Einspeisung in Netz heute: ${formatPowerValueDay(exportDay)}`;
        this.menuItemObtain.label.text = `Bezug aus Netz heute: ${formatPowerValueDay(importDay)}`;

        // Battery handling
        const battery = sensors.BATTERY_CHARGE_LEVEL.value;
        const chargeVal = sensors.BATTERY_CHARGE_DISCHARGE.value;

        this._iconBatteryCharge.hide();
        this._iconBatteryDischarge.hide();
        this._labelChargeDischarge.set_text("");

        if ( battery > 0 ) {
            this.menuItemBattery.label.text = `Akku: ${battery} %`;
        }
        if (json.batteryStatus === "charge" || json.batteryStatus === "discharge") {
            const isCharging = json.batteryStatus === "charge";
            this._iconBatteryCharge.visible = isCharging;
            this._iconBatteryDischarge.visible = !isCharging;
            this._iconBattery.show();
            this._labelBattery.set_text(`${battery} %`);

            const chargeText = formatPowerValue(Math.abs(chargeVal));
            this._labelChargeDischarge.set_text(chargeText);
        } else {
            this._iconBattery.hide();
            this._labelBattery.set_text("");
            if (battery === 0)
                this.menuItemBattery.label.text = "Akku: -leer-";
        }

        // Import/Export handling
        let impExp = sensors.POWER_EXPORT.value;
        this._iconImport.hide();
        this._iconExport.hide();
        this._labelImportExport.set_text("");

        if (impExp > 25) {
            this._iconExport.show();
            this._labelImportExport.set_text(formatPowerValue(impExp));
        } else if (impExp < -25) {
            impExp *= -1;
            this._iconImport.show();
            this._labelImportExport.set_text(formatPowerValue(impExp));
        }

        // Wallbox handling
        const wallboxStatus = json.wallboxStatus;
        this._iconWallbox.visible = this._showWallbox && wallboxStatus === "Charging";
        this.menuItemWallbox.label.text = `Wallbox: ${formatWallboxStatus(wallboxStatus)}`;

        const carConnectedNotCharging = WALLBOX_CAR_CONNECTED_NOT_CHARGING_STATUSES.includes(wallboxStatus);
        const isCharging = wallboxStatus === "Charging";
        this._setButtonEnabled(this.buttonStartCharging, carConnectedNotCharging);
        this._setButtonEnabled(this.buttonStopCharging, isCharging);
    }

    updateSvgIfOpen() {
        if (!this._menuStatus) return;

        const url = this._endpoint('image');
        if (!url) return;

        const request = Soup.Message.new('GET', url);

        session.send_and_read_async(request, GLib.PRIORITY_DEFAULT, null, (session, result) => {
            if (!this._indicator)
                return;
            try {
                const bytes = session.send_and_read_finish(result);
                const tmpDir = GLib.get_tmp_dir();
                const tmpPath = GLib.build_filenamev([tmpDir, `status-${Date.now()}.svg`]);
                GLib.file_set_contents(tmpPath, bytes.get_data());

                const file = Gio.File.new_for_path(tmpPath);
                const gicon = new Gio.FileIcon({ file });

                this.svg.set_gicon(gicon);
                this.svg.queue_redraw();

                GLib.timeout_add_seconds(GLib.PRIORITY_DEFAULT, 10, () => {
                    try { file.delete(null); } catch (e) { logError(e); }
                    return GLib.SOURCE_REMOVE;
                });
            } catch (e) {
                logError(e);
            }
        });
    }
}

// === Netzwerkabfragen ===

function pollApi(ebs) {
    const url = ebs._endpoint();
    if (!url) {
        ebs._setDegraded(NO_URL_TEXT);
        return;
    }

    const request = Soup.Message.new('GET', url);

    session.send_and_read_async(request, GLib.PRIORITY_DEFAULT, null, (session, result) => {
        // Die Antwort kann nach disable() eintreffen, dann sind die Widgets weg.
        if (!ebs._indicator)
            return;
        try {
            const bytes = session.send_and_read_finish(result);
            const str = imports.byteArray.toString(bytes.get_data());
            const json = JSON.parse(str);
            ebs.updateFromJson(json);
        } catch (e) {
            ebs._setDegraded(NO_DATA_TEXT);
        }
    });

    ebs.updateSvgIfOpen();
    ebs.updateChargeGuardIfOpen();
}

// === Aufräumen alter SVGs ===

function cleanupOldTempSVGs() {
    const tmpDir = GLib.get_tmp_dir();
    const dir = Gio.File.new_for_path(tmpDir);

    try {
        const enumerator = dir.enumerate_children('standard::*', Gio.FileQueryInfoFlags.NONE, null);
        let info;
        while ((info = enumerator.next_file(null)) !== null) {
            const name = info.get_name();
            if (name.startsWith('status-') && name.endsWith('.svg')) {
                try {
                    dir.get_child(name).delete(null);
                    log(`[ebs@db0x.de] Gelöscht: ${name}`);
                } catch (e) {
                    log(`[ebs@db0x.de] Konnte ${name} nicht löschen: ${e.message}`);
                }
            }
        }
        enumerator.close(null);
    } catch (e) {
        logError(e, '[ebs@db0x.de] Fehler beim Aufräumen von /tmp');
    }
}
