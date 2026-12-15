const api = require('../../utils/api');
const content = require('../../utils/content');
const nav = require('../../utils/navigation');
const { unload } = require('../../utils/page');
Page({
  data: {
    article: null,
    body: '',
    images: [],
    files: [],
    related: [],
    previous: null,
    next: null,
    loading: true,
    error: '',
    playing: false,
    downloading: false,
  },
  onLoad(options) {
    this._options = options;
    this.reload();
  },
  onUnload() {
    unload.call(this);
    if (this._audio) this._audio.destroy();
  },
  onHide() {
    if (this._audio) this._audio.pause();
  },
  async reload() {
    this.setData({ loading: true, error: '' });
    try {
      const options = this._options;
      if (!options.id && !options.slug) throw new Error('未指定文章。');
      const raw = await api.get('/article/' + (options.id ? encodeURIComponent(options.id) : 'slug/' + encodeURIComponent(options.slug)));
      // Do not send the full CMS entity plus duplicate HTML/plain text through
      // setData; native view updates have a much smaller payload budget than HTTP.
      const article = {
        id: String(raw.id),
        title: content.plain(raw.title || '无标题'),
        subtitle: raw.subtitle || '',
        date: String(raw.publishDate || '').slice(0, 10),
        author: raw.author || '',
        source: raw.source || '',
        views: raw.views || 0,
        channelId: raw.channelId || '',
        channel: raw.channel || null,
        order: raw.order,
        tags: raw.tags || [],
        plainText: raw.text ? '' : raw.plainText || '',
        video: content.absoluteUrl(raw.video),
        audio: content.absoluteUrl(raw.audio),
      };
      const files = (raw.fileList || []).map((file) => ({ ...file, url: content.absoluteUrl(file.url) }));
      if (raw.file) files.unshift({ name: raw.fileName || '下载附件', url: content.absoluteUrl(raw.file) });
      if (raw.doc) files.unshift({ name: '阅读 PDF 文档', url: content.absoluteUrl(raw.doc), fileType: 'pdf' });
      const images = (raw.imageList || []).map((image) => ({ ...image, url: content.absoluteUrl(image.url) })).filter((image) => image.url);
      if (this._unloaded) return;
      this.setData({ article, body: content.richText(raw.text), files: files.filter((file) => file.url), images, loading: false });
      wx.setNavigationBarTitle({ title: article.title });
      if (!this._counted) {
        this._counted = true;
        api
          .get('/article/view/' + article.id)
          .then((views) => {
            if (!this._unloaded && typeof views === 'number') this.setData({ 'article.views': views });
          })
          .catch(() => {});
      }
      const params = {
        id: article.id,
        channelId: article.channelId,
        order: article.order,
        isDesc: !article.channel || article.channel.orderDesc !== false,
      };
      const hasNeighbours = article.channelId && article.order != null;
      const [related, previous, next] = await Promise.all([
        api.get('/article/' + article.id + '/related', { limit: 5 }).catch(() => []),
        hasNeighbours ? api.get('/article/next', params).catch(() => null) : null,
        hasNeighbours ? api.get('/article/prev', params).catch(() => null) : null,
      ]);
      if (!this._unloaded) this.setData({ related: related.map(content.article), previous: previous || null, next: next || null });
    } catch (error) {
      if (!this._unloaded) this.setData({ error: error.message, loading: false });
    }
  },
  retry() {
    this.reload();
  },
  neighbour(event) {
    nav.go('article', { id: event.currentTarget.dataset.id }, true);
  },
  channel() {
    if (this.data.article.channelId) nav.go('channel', { id: this.data.article.channelId });
  },
  preview(event) {
    wx.previewImage({ current: event.currentTarget.dataset.url, urls: this.data.images.map((image) => image.url) });
  },
  audio() {
    if (!this._audio) {
      this._audio = wx.createInnerAudioContext();
      this._audio.src = this.data.article.audio;
      this._audio.onPlay(() => this.setData({ playing: true }));
      this._audio.onPause(() => this.setData({ playing: false }));
      this._audio.onEnded(() => this.setData({ playing: false }));
      this._audio.onError(() => {
        this.setData({ playing: false });
        wx.showToast({ title: '音频播放失败，请重试', icon: 'none' });
      });
    }
    if (this.data.playing) this._audio.pause();
    else this._audio.play();
  },
  download(event) {
    if (this.data.downloading) return;
    const file = this.data.files[event.currentTarget.dataset.index];
    const match = (file.name || '').match(/\.(docx?|xlsx?|pptx?|pdf)$/i) || file.url.split(/[?#]/)[0].match(/\.(docx?|xlsx?|pptx?|pdf)$/i);
    const fileType = file.fileType || (match && match[1].toLowerCase());
    if (!fileType) {
      wx.setClipboardData({ data: file.url });
      return;
    }
    this.setData({ downloading: true });
    wx.downloadFile({
      url: file.url,
      success: (result) => {
        if (result.statusCode !== 200) {
          wx.showToast({ title: '下载失败，请重试', icon: 'none' });
          return;
        }
        wx.openDocument({
          filePath: result.tempFilePath,
          fileType,
          showMenu: true,
          fail() {
            wx.showToast({ title: '无法打开此文档', icon: 'none' });
          },
        });
      },
      fail() {
        wx.showToast({ title: '下载失败，请检查网络', icon: 'none' });
      },
      complete: () => {
        if (!this._unloaded) this.setData({ downloading: false });
      },
    });
  },
  onShareAppMessage() {
    return {
      title: (this.data.article && this.data.article.title) || '文章',
      path: '/pages/article/index?id=' + ((this.data.article && this.data.article.id) || ''),
    };
  },
});
