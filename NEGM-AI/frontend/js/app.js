/**
 * Shared client utilities for NEGM AI static frontend (GitHub Pages / Nginx / Local).
 * Zero hardcoded secrets: Backend API URL, JWT, and optional Playground key stay in localStorage/sessionStorage.
 */

const NegmApp = {
  getBackendBase() {
    const saved = (localStorage.getItem('negm_backend_url') || '').trim();
    if (saved) return saved.replace(/\/$/, '');
    if (window.location.origin.startsWith('http') && !window.location.origin.includes('github.io')) {
      return window.location.origin.replace(/\/$/, '');
    }
    return 'http://127.0.0.1:8000';
  },

  setBackendBase(url) {
    localStorage.setItem('negm_backend_url', (url || '').trim().replace(/\/$/, ''));
  },

  getJwt() {
    return localStorage.getItem('negm_jwt') || '';
  },

  setJwt(token) {
    if (token) localStorage.setItem('negm_jwt', token);
    else localStorage.removeItem('negm_jwt');
  },

  getLang() {
    return localStorage.getItem('negm_lang') || 'ar';
  },

  toggleLang() {
    const next = this.getLang() === 'ar' ? 'en' : 'ar';
    localStorage.setItem('negm_lang', next);
    this.applyLanguage();
  },

  applyLanguage() {
    const lang = this.getLang();
    document.documentElement.lang = lang;
    document.documentElement.dir = lang === 'ar' ? 'rtl' : 'ltr';
    document.querySelectorAll('[data-ar][data-en]').forEach(el => {
      el.textContent = lang === 'ar' ? el.getAttribute('data-ar') : el.getAttribute('data-en');
    });
  },

  async apiFetch(path, options = {}) {
    const url = `${this.getBackendBase()}${path}`;
    const headers = Object.assign({}, options.headers || {});
    if (this.getJwt() && !headers['Authorization'] && !headers['X-API-Key']) {
      headers['Authorization'] = `Bearer ${this.getJwt()}`;
    }
    const resp = await fetch(url, { ...options, headers });
    const text = await resp.text();
    let json = null;
    try { json = JSON.parse(text); } catch (_) { json = { raw: text }; }
    if (!resp.ok) {
      throw new Error(json?.detail || json?.error || `HTTP ${resp.status}`);
    }
    return json;
  },

  initNavbar() {
    this.applyLanguage();
    const backendInput = document.getElementById('globalBackendUrl');
    if (backendInput) {
      backendInput.value = this.getBackendBase();
      backendInput.addEventListener('change', () => {
        this.setBackendBase(backendInput.value);
      });
    }
    const langBtn = document.getElementById('langToggleBtn');
    if (langBtn) {
      langBtn.addEventListener('click', () => this.toggleLang());
    }
  }
};

document.addEventListener('DOMContentLoaded', () => NegmApp.initNavbar());
