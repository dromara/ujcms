const api = require('../../utils/api');
const content = require('../../utils/content');
const nav = require('../../utils/navigation');
const { loadList, listData, unload } = require('../../utils/page');
Page({
  data: { ...listData, site: {}, channels: [], focus: [], hot: [], stats: null },
  onLoad() {
    this._pageSize = api.config.pageSize;
    this.reload();
  },
  onUnload: unload,
  onPullDownRefresh() {
    this.reload(true);
  },
  onReachBottom() {
    this.loadMore();
  },
  async reload(force = false) {
    this.setData({ loading: true, error: '' });
    try {
      const { site, channels } = await getApp().bootstrap(force);
      if (this._unloaded) return;
      this.setData({ site, channels: channels.slice(0, 8) });
      wx.setNavigationBarTitle({ title: site.name || 'UJCMS' });
      const extras = Promise.all([
        api.get('/block-item', { block: 'focus', isEnabled: true, limit: 4 }).catch(() => []),
        api.get('/article', { orderBy: 'weekViews_desc', limit: 5 }).catch(() => []),
        api.get('/site/buffer/' + site.id).catch(() => null),
      ]).then(([focus, hot, stats]) => {
        if (!this._unloaded)
          this.setData({
            focus: focus.map((item) => ({ ...item, image: content.absoluteUrl(item.mobileImage || item.image) })),
            hot: hot.map(content.article),
            stats,
          });
      });
      await Promise.all([this.load(true), extras]);
    } catch (error) {
      if (!this._unloaded) this.setData({ error: error.message, loading: false });
    } finally {
      wx.stopPullDownRefresh();
    }
  },
  load(reset) {
    return loadList(
      this,
      reset,
      (page) =>
        api.get('/article/page', {
          channel: api.config.homeChannel,
          isIncludeSubChannel: true,
          orderBy: 'publishDate_desc',
          page,
          pageSize: api.config.pageSize,
        }),
      content.article,
    );
  },
  loadMore() {
    return this.load(false);
  },
  retry() {
    return this.data.pageNumber ? this.load(false) : this.reload();
  },
  search() {
    nav.go('search');
  },
  channel(event) {
    nav.go('channel', { id: event.currentTarget.dataset.id });
  },
  focus(event) {
    const item = this.data.focus[event.currentTarget.dataset.index];
    if (item.articleId) nav.go('article', { id: item.articleId });
    else nav.openLink(item.url);
  },
  onShareAppMessage() {
    return { title: this.data.site.name || 'UJCMS', path: '/pages/home/index' };
  },
});
