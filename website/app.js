(() => {
  const TRANSLATIONS = {
    de: {
      "skip": "Zum Inhalt springen",
      "nav.features": "Features",
      "nav.security": "Sicherheit",
      "nav.download": "Download",
      "nav.start": "Build",
      "nav.faq": "FAQ",
      "theme.to_dark": "Dark",
      "theme.to_light": "Light",
      "hero.eyebrow": "Public Beta · Open Source · Local-First · Agentless SSH",
      "hero.title": "Dein Raspberry Pi & Linux Server. Nativ gesteuert.",
      "hero.lead": "Pi-Desk verbindet einen schnellen Rust-Core mit nativen Apps für macOS (SwiftUI) und Android (Jetpack Compose). Live-Metriken, Docker, systemd, SSH-Terminal, Dateibrowser und 40-Pin GPIO laufen komplett ohne Cloud.",
      "hero.cta_primary": "Beta herunterladen",
      "hero.cta_secondary": "Sicherheitsmodell",
      "preview.tab.overview": "Übersicht",
      "preview.tab.docker": "Docker & Logs",
      "preview.tab.terminal": "Terminal",
      "preview.cpu": "CPU-Auslastung",
      "preview.temp": "SoC-Temperatur",
      "preview.throttling": "Kein Throttling",
      "preview.net": "Netzwerk (eth0)",
      "features.title": "Alles für Pi & Homelab in einer App",
      "features.sub": "Läuft direkt über SSH. Für 7-Tage-Historie und Alerts lässt sich optional der Rust Pi-Agent dazuschalten.",
      "f1.t": "Live-Telemetrie & Throttling",
      "f1.d": "CPU gesamt & pro Kern, Load, RAM/Swap, Disk, Netzwerk (auto-skaliert) sowie SoC-Temperatur inkl. Pi-Throttling-Flags.",
      "f2.t": "Prozess-Manager",
      "f2.d": "Prozesse nach CPU, RAM oder PID filtern, sortieren und bei Bedarf mit SIGTERM oder SIGKILL sicher beenden.",
      "f3.t": "Docker & Live-Logs",
      "f3.d": "Container-Sparklines, Health/OOM/Restart-Badges, Inspect-Details (maskierte Secrets) und Live-Streaming via docker logs -f.",
      "f4.t": "systemd & journalctl",
      "f4.d": "Dienste filtern (Aktiv/Fehler/Inaktiv), starten, stoppen, neu laden (mit On-Demand-Sudo) und Logs direkt einsehen.",
      "f5.t": "Integriertes SSH-Terminal",
      "f5.d": "Echte interaktive xterm-256color PTY-Shell über russh, inklusive Quick-Chips für typische Raspberry-Pi-Befehle.",
      "f6.t": "Remote-Dateibrowser",
      "f6.d": "Ordner durchsuchen, Config-Dateien direkt im Editor bearbeiten und speichern, Dateien hoch- oder herunterladen.",
      "f7.t": "40-Pin GPIO Inspektor",
      "f7.d": "Visuelles 2×20 Pinout über pinctrl / raspi-gpio mit direkter HIGH/LOW/IN/OUT-Steuerung für unterstützte BCM-Pins.",
      "f8.t": "QR-Export & Pi-Agent",
      "f8.d": "Host-Profile mit AES-256-GCM zwischen macOS & Android teilen oder optionalen Rust-Daemon für 7-Tage-Historie nutzen.",
      "sec.title": "Security & Privacy by Design",
      "sec.sub": "Deine Zugangsdaten und Host-Profile bleiben lokal auf deinen Geräten.",
      "s1.t": "SSH Trust & Key-Scoping",
      "s1.d": "Prüft ~/.ssh/known_hosts + TOFU-Fingerprints, nutzt IdentitiesOnly-scoped ssh-agent und fragt vor ~/.ssh/config-Import explizit nach.",
      "s2.t": "Keychain & Keystore",
      "s2.d": "Passwörter, Key-Passphrasen, Sudo-Secrets und Agent-Tokens liegen ausschließlich im macOS Keychain bzw. Android Keystore.",
      "s3.t": "Verschlüsselter Transfer",
      "s3.d": "Host-Exporte nutzen PBKDF2-HMAC-SHA256 (210.000 Iterationen) + AES-256-GCM und übertragen niemals Passwörter oder Private Keys.",
      "dl.title": "Download & Installation",
      "dl.sub": "Fertige Beta-Builds für macOS, Android und den optionalen Pi-Agent.",
      "dl.mac.t": "macOS (Apple Silicon)",
      "dl.mac.d": "Installiere über Homebrew (alxndrbauer/tap/pi-desk@beta) oder lade Pi-Desk-macos-arm64.zip von GitHub Releases. Mit --no-quarantine oder xattr -cr umgehst du den Gatekeeper-Hinweis der Ad-hoc-Signatur.",
      "dl.mac.cta": "Homebrew Tap",
      "dl.android.t": "Android (APK)",
      "dl.android.d": "Lade Pi-Desk-android-release.apk (mit Update-Check) oder Pi-Desk-android-fdroid-release.apk (für F-Droid / IzzyOnDroid ohne Update-Check) herunter. Signatur SHA-256: a665cf98…0eaf23.",
      "dl.android.cta": "GitHub Releases",
      "dl.agent.t": "Pi-Agent & Prüfung",
      "dl.agent.d": "Für 7-Tage-Historie auf dem Pi liegen pidesk-agent-linux-aarch64.tar.gz und install-pidesk-agent.sh bereit. Alle Downloads lassen sich über SHA256SUMS.txt und gh attestation verify prüfen.",
      "dl.agent.cta": "Alle Assets",
      "dl.brew_label": "macOS Homebrew (Beta)",
      "start.title": "Build aus dem Quellcode",
      "start.sub": "Direkt aus dem Monorepo bauen oder den Demo-Pi-5-Simulator ohne Hardware testen.",
      "start.agent": "Optionaler Pi-Agent (Demo / Raspberry Pi)",
      "btn.copy": "Kopieren",
      "btn.copied": "Kopiert!",
      "faq.title": "Häufige Fragen",
      "faq.q1": "Muss ich auf dem Raspberry Pi extra Software installieren?",
      "faq.a1": "Nein. Im Standard-Modus arbeitet Pi-Desk komplett agentless über SSH. Nur wenn du eine persistente 7-Tage-Metrik-Historie und Schwellwert-Alerts möchtest, kannst du optional pidesk-agent installieren.",
      "faq.q2": "Funktioniert Pi-Desk auch mit meiner bestehenden ~/.ssh/config?",
      "faq.a2": "Ja. Auf macOS fragt Pi-Desk beim ersten Start um Erlaubnis, übernimmt deine SSH-Config-Hosts (inkl. Host-*-Defaults), nutzt deinen ssh-agent (IdentitiesOnly) und gleicht ~/.ssh/known_hosts automatisch ab.",
      "faq.q3": "Welche Raspberry-Pi-Modelle und Linux-Systeme werden unterstützt?",
      "faq.a3": "Alle Raspberry Pi Modelle mit Raspberry Pi OS / Debian / Ubuntu (inkl. Pi 4 & Pi 5 mit pinctrl und vcgencmd) sowie Standard-Linux-Server über /proc, systemd und Docker.",
      "faq.q4": "Wie sicher ist der QR-Host-Export zwischen macOS und Android?",
      "faq.a4": "Die Host-Metadaten werden lokal mit deiner Passphrase über PBKDF2-HMAC-SHA256 (210.000 Iterationen) und AES-256-GCM verschlüsselt. Passwörter und Private Keys werden dabei niemals exportiert.",
      "faq.q5": "Unter welcher Lizenz steht Pi-Desk?",
      "faq.a5": "Pi-Desk ist Open Source unter der MPL-2.0-Lizenz (Mozilla Public License 2.0) und kann kostenlos genutzt, angepasst und selbst gehostet werden."
    },
    en: {
      "skip": "Skip to content",
      "nav.features": "Features",
      "nav.security": "Security",
      "nav.download": "Download",
      "nav.start": "Build",
      "nav.faq": "FAQ",
      "theme.to_dark": "Dark",
      "theme.to_light": "Light",
      "hero.eyebrow": "Public Beta · Open Source · Local-First · Agentless SSH",
      "hero.title": "Your Raspberry Pi & Linux Server. Native Control.",
      "hero.lead": "Pi-Desk pairs a shared Rust core with native macOS (SwiftUI) and Android (Jetpack Compose) apps. Live metrics, Docker, systemd, SSH terminal, file browser, and 40-pin GPIO run without a cloud backend.",
      "hero.cta_primary": "Download Beta",
      "hero.cta_secondary": "Security Model",
      "preview.tab.overview": "Overview",
      "preview.tab.docker": "Docker & Logs",
      "preview.tab.terminal": "Terminal",
      "preview.cpu": "CPU Usage",
      "preview.temp": "SoC Temperature",
      "preview.throttling": "No Throttling",
      "preview.net": "Network (eth0)",
      "features.title": "Everything for Pi & Homelab in One App",
      "features.sub": "Works agentless over SSH by default. Pair with the optional Rust Pi-Agent for 7-day history and threshold alerts.",
      "f1.t": "Live Telemetry & Throttling",
      "f1.d": "Total & per-core CPU, load, RAM/Swap, disk, auto-scaled network I/O, and SoC temperature with Pi throttling flags.",
      "f2.t": "Process Manager",
      "f2.d": "Filter and sort processes by CPU, RAM, or PID, and terminate safely with SIGTERM or SIGKILL confirmation.",
      "f3.t": "Docker & Live Logs",
      "f3.d": "Container sparklines, health/OOM/restart badges, inspect details (masked secrets), and live docker logs -f streaming.",
      "f4.t": "systemd & journalctl",
      "f4.d": "Filter units (Active/Failed/Inactive), start, stop, restart, or reload with on-demand sudo, and read journalctl logs.",
      "f5.t": "Integrated SSH Terminal",
      "f5.d": "Interactive xterm-256color PTY shell over russh, including quick chips for common Raspberry Pi commands.",
      "f6.t": "Remote File Browser",
      "f6.d": "Browse remote directories, preview and edit config files inline, upload local files, and download safely.",
      "f7.t": "40-Pin GPIO Inspector",
      "f7.d": "Visual 2×20 pin header via pinctrl / raspi-gpio with direct HIGH/LOW/IN/OUT control for supported BCM pins.",
      "f8.t": "QR Export & Pi-Agent",
      "f8.d": "Transfer host profiles between macOS & Android with AES-256-GCM or run the optional Rust daemon for 7-day history.",
      "sec.title": "Security & Privacy by Design",
      "sec.sub": "Your credentials and host profiles stay locally on your devices.",
      "s1.t": "SSH Trust & Key Scoping",
      "s1.d": "Verifies ~/.ssh/known_hosts + TOFU fingerprints, enforces IdentitiesOnly ssh-agent scoping, and asks consent for ~/.ssh/config.",
      "s2.t": "Keychain & Keystore",
      "s2.d": "Passwords, passphrases, sudo secrets, and agent tokens live exclusively in macOS Keychain or Android Keystore.",
      "s3.t": "Encrypted Transfer",
      "s3.d": "Host exports use PBKDF2-HMAC-SHA256 (210,000 iterations) + AES-256-GCM and never include passwords or private keys.",
      "dl.title": "Download & Install",
      "dl.sub": "Pre-built beta releases for macOS, Android, and the optional Pi-Agent.",
      "dl.mac.t": "macOS (Apple Silicon)",
      "dl.mac.d": "Install via Homebrew (alxndrbauer/tap/pi-desk@beta) or download Pi-Desk-macos-arm64.zip from GitHub Releases. Pass --no-quarantine or run xattr -cr once for the ad-hoc signed app.",
      "dl.mac.cta": "Homebrew Tap",
      "dl.android.t": "Android (APK)",
      "dl.android.d": "Download Pi-Desk-android-release.apk (with update checks) or Pi-Desk-android-fdroid-release.apk (for F-Droid / IzzyOnDroid without update checks). Signing SHA-256: a665cf98…0eaf23.",
      "dl.android.cta": "GitHub Releases",
      "dl.agent.t": "Pi-Agent & Verification",
      "dl.agent.d": "For 7-day history on your Pi, grab pidesk-agent-linux-aarch64.tar.gz and install-pidesk-agent.sh. Verify every download against SHA256SUMS.txt or with gh attestation verify.",
      "dl.agent.cta": "All Assets",
      "dl.brew_label": "macOS Homebrew (Beta)",
      "start.title": "Build from Source",
      "start.sub": "Build directly from the monorepo or test without hardware using the built-in Demo Pi 5 simulator.",
      "start.agent": "Optional Pi-Agent (Demo / Raspberry Pi)",
      "btn.copy": "Copy",
      "btn.copied": "Copied!",
      "faq.title": "Frequently Asked Questions",
      "faq.q1": "Do I need to install anything on my Raspberry Pi?",
      "faq.a1": "No. By default Pi-Desk runs completely agentless over SSH. Only install the optional pidesk-agent daemon if you want 7-day persistent history and threshold alerts.",
      "faq.q2": "Does Pi-Desk work with my existing ~/.ssh/config?",
      "faq.a2": "Yes. On macOS, Pi-Desk asks for permission on first launch, imports your SSH config hosts (with Host * defaults), uses ssh-agent (IdentitiesOnly), and checks ~/.ssh/known_hosts.",
      "faq.q3": "Which Raspberry Pi models and Linux hosts are supported?",
      "faq.a3": "All Raspberry Pi models running Raspberry Pi OS / Debian / Ubuntu (including Pi 4 & Pi 5 with pinctrl and vcgencmd), plus standard Linux servers with /proc, systemd, and Docker.",
      "faq.q4": "How secure is the QR host export between macOS and Android?",
      "faq.a4": "Host metadata is encrypted locally with your passphrase using PBKDF2-HMAC-SHA256 (210,000 iterations) and AES-256-GCM. Passwords and private keys are never exported.",
      "faq.q5": "What license does Pi-Desk use?",
      "faq.a5": "Pi-Desk is open source under the Mozilla Public License 2.0 (MPL-2.0) and free to use, modify, and self-host."
    }
  };

  // Two-state Dark Mode Toggle (Modern Web Guidance)
  const metaColorScheme = document.querySelector('meta[name="color-scheme"]');
  const themeBtn = document.getElementById("theme-toggle");

  function getSystemScheme() {
    return window.matchMedia("(prefers-color-scheme: dark)").matches ? "dark" : "light";
  }

  function getStoredScheme() {
    try {
      const v = localStorage.getItem("color-scheme");
      return v === "light" || v === "dark" ? v : null;
    } catch {
      return null;
    }
  }

  function applyScheme(stored) {
    if (metaColorScheme) {
      metaColorScheme.content = stored ?? "light dark";
    }
  }

  if (themeBtn) {
    themeBtn.addEventListener("click", () => {
      const currentRendered = getStoredScheme() ?? getSystemScheme();
      const target = currentRendered === "dark" ? "light" : "dark";
      const system = getSystemScheme();
      try {
        if (target === system) {
          localStorage.removeItem("color-scheme");
          applyScheme(null);
        } else {
          localStorage.setItem("color-scheme", target);
          applyScheme(target);
        }
      } catch {
        applyScheme(target === system ? null : target);
      }
    });
  }

  window.addEventListener("storage", (e) => {
    if (e.key === "color-scheme") {
      applyScheme(e.newValue === "light" || e.newValue === "dark" ? e.newValue : null);
    }
  });

  // Bilingual DE/EN Switcher
  let currentLang = "de";
  try {
    const savedLang = localStorage.getItem("pidesk-lang");
    if (savedLang === "de" || savedLang === "en") {
      currentLang = savedLang;
    } else if (navigator.language && !navigator.language.toLowerCase().startsWith("de")) {
      currentLang = "en";
    }
  } catch {}

  function applyLang(lang) {
    currentLang = lang;
    document.documentElement.lang = lang;
    const dict = TRANSLATIONS[lang] || TRANSLATIONS.de;
    document.querySelectorAll("[data-i18n]").forEach((el) => {
      const key = el.getAttribute("data-i18n");
      if (key && dict[key]) {
        el.textContent = dict[key];
      }
    });
    document.querySelectorAll(".lang-btn").forEach((btn) => {
      btn.setAttribute("aria-pressed", String(btn.dataset.lang === lang));
    });
  }

  document.querySelectorAll(".lang-btn").forEach((btn) => {
    btn.addEventListener("click", () => {
      const lang = btn.dataset.lang === "en" ? "en" : "de";
      try {
        localStorage.setItem("pidesk-lang", lang);
      } catch {}
      applyLang(lang);
    });
  });

  applyLang(currentLang);

  // Interactive Preview Tabs
  const tabs = document.querySelectorAll('.preview-tablist [role="tab"]');
  const panels = document.querySelectorAll('.preview-body [role="tabpanel"]');
  tabs.forEach((tab) => {
    tab.addEventListener("click", () => {
      const targetId = tab.getAttribute("aria-controls");
      tabs.forEach((t) => t.setAttribute("aria-selected", String(t === tab)));
      panels.forEach((p) => {
        p.hidden = p.id !== targetId;
      });
    });
  });

  // Copy Quickstart Snippets
  document.querySelectorAll(".copy-btn").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const text = btn.getAttribute("data-copy") || "";
      try {
        await navigator.clipboard.writeText(text);
        const dict = TRANSLATIONS[currentLang] || TRANSLATIONS.de;
        btn.textContent = dict["btn.copied"];
        setTimeout(() => {
          btn.textContent = dict["btn.copy"];
        }, 1600);
      } catch {}
    });
  });
})();
