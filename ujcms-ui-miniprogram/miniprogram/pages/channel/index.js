const api = require('../../utils/api');
const content = require('../../utils/content');
const nav = require('../../utils/navigation');
const { loadList, listData, unload } = require('../../utils/page');
Page({
  data: { ...listData, channel: null, children: [], groups: [], selected: {}, body: '', single: false },
  onLoad(options) {
    this._options = options;
    this.reload();
  },
  onUnload: unload,
  onPullDownRefresh() {
    this.reload();
  },
  onReachBottom() {
    if (!this.data.single) this.loadMore();
  },
  async reload() {
    this.setData({ loading: true, error: '' });
    try {
      const options = this._options;
      if (!options.id && !options.slug) throw new Error('未指定栏目。');
      const channel = await api.get(
        '/channel/' + (options.id ? encodeURIComponent(options.id) : 'slug/' + encodeURIComponent(options.slug)),
      );
      const children = await api.get('/channel', { parentId: channel.id, isNav: true });
      if (this._unloaded) return;
      const single = channel.type === 2 || channel.channelTemplate === 'channel_about';
      this.setData({ channel, children, single, body: content.richText(channel.text) });
      wx.setNavigationBarTitle({ title: channel.name || '栏目' });
      if (channel.type === 4 && children.length) {
        nav.go('channel', { id: children[0].id }, true);
        return;
      }
      if (single || channel.type === 3 || channel.type === 4) {
        this.setData({ loading: false });
        return;
      }
      const fields = ((channel.articleModel && channel.articleModel.fieldList) || []).filter(
        (field) => ['radio', 'checkbox', 'select', 'multipleSelect'].includes(field.type) && field.dictTypeId,
      );
      const groups = await Promise.all(
        fields.map(async (field) => ({ code: field.code, field, dicts: await api.get('/dict', { typeId: field.dictTypeId }) })),
      );
      if (this._unloaded) return;
      this._pageSize = Math.min(100, Math.max(1, Number(channel.pageSize) || 10));
      this.setData({ groups });
      await this.load(true);
    } catch (error) {
      if (!this._unloaded) this.setData({ error: error.message, loading: false });
    } finally {
      wx.stopPullDownRefresh();
    }
  },
  load(reset) {
    const { channel, groups, selected } = this.data;
    return loadList(
      this,
      reset,
      (page) =>
        api.get('/article/page', {
          channelId: channel.id,
          isIncludeSubChannel: true,
          page,
          pageSize: this._pageSize,
          orderBy: channel.orderDesc ? 'sticky_desc,order_desc' : 'sticky_desc,order_asc',
          ...content.facetQuery(groups, selected),
        }),
      content.article,
    );
  },
  filter(event) {
    const { code, value } = event.currentTarget.dataset;
    this.setData({ selected: { ...this.data.selected, [code]: String(value) } });
    this.load(true);
  },
  child(event) {
    nav.go('channel', { id: event.currentTarget.dataset.id });
  },
  external() {
    nav.openLink(this.data.channel.url);
  },
  loadMore() {
    return this.load(false);
  },
  retry() {
    return this.data.pageNumber ? this.load(false) : this.reload();
  },
  onShareAppMessage() {
    return {
      title: (this.data.channel && this.data.channel.name) || '栏目',
      path: '/pages/channel/index?id=' + ((this.data.channel && this.data.channel.id) || ''),
    };
  },
});
