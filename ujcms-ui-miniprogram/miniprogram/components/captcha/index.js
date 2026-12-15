const api = require('../../utils/api');
Component({
  data: { image: '', value: '', loading: false, error: '' },
  lifetimes: {
    attached() {
      this.refresh();
    },
    detached() {
      this._version = (this._version || 0) + 1;
    },
  },
  methods: {
    async refresh() {
      const version = (this._version = (this._version || 0) + 1);
      this._token = '';
      this.setData({ value: '', image: '', loading: true, error: '' });
      try {
        const result = await api.get('/captcha', { type: 'char' });
        if (version !== this._version) return;
        if (result.type !== 'char' || !result.token || !result.image) throw new Error('验证码加载失败，请重试。');
        this._token = result.token;
        this._expires = Date.now() + result.expiresIn * 1000;
        this.setData({ image: 'data:image/png;base64,' + result.image });
      } catch (error) {
        if (version === this._version) this.setData({ error: error.message });
      } finally {
        if (version === this._version) this.setData({ loading: false });
      }
    },
    input(event) {
      this.setData({ value: event.detail.value });
    },
    answer() {
      if (!this._token || this.data.loading) throw new Error('请等待验证码加载，或点击换一张。');
      if (Date.now() >= this._expires) {
        this.refresh();
        throw new Error('验证码已过期，请重新填写。');
      }
      if (!this.data.value.trim()) throw new Error('请输入图形验证码。');
      return { captchaToken: this._token, captcha: this.data.value.trim() };
    },
  },
});
