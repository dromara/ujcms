const api = require('./utils/api');

App({
  globalData: { site: null, config: null, channels: [] },
  onLaunch() {
    this.bootstrap().catch(() => {});
  },
  bootstrap(force = false) {
    if (!force && this._bootstrap) return this._bootstrap;
    const pending = Promise.all([
      api.get(api.config.siteId ? '/site/' + encodeURIComponent(api.config.siteId) : '/site/current'),
      api.get('/env/config'),
      api.get('/channel', { isNav: true }),
    ])
      .then(([site, config, channels]) => {
        this.globalData = { ...this.globalData, site, config, channels };
        return this.globalData;
      })
      .catch((error) => {
        if (this._bootstrap === pending) this._bootstrap = null;
        throw error;
      });
    this._bootstrap = pending;
    return pending;
  },
});
