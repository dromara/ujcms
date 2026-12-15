const api = require('./api');
const encrypt = require('../vendor/sm2');
async function encryptPassword(password) {
  if (!password) throw new Error('请输入密码。');
  if (typeof wx.getRandomValues !== 'function') throw new Error('请升级微信后再登录。');
  const [key, entropy] = await Promise.all([
    api.get('/env/client-public-key'),
    new Promise((resolve, reject) =>
      wx.getRandomValues({
        length: 64,
        success(result) {
          resolve(result.randomValues);
        },
        fail() {
          reject(new Error('无法获取安全随机数，请重试。'));
        },
      }),
    ),
  ]);
  return wx.arrayBufferToBase64(encrypt(password, key, entropy));
}
function validatePassword(password, security = {}) {
  const min = Number(security.passwordMinLength || 0);
  const max = Number(security.passwordMaxLength || 64);
  if (!password || password.length < min || password.length > max)
    throw new Error('密码长度须为 ' + Math.max(1, min) + '–' + max + ' 个字符。');
  if (security.passwordPattern && !new RegExp('^(?:' + security.passwordPattern + ')$').test(password))
    throw new Error('密码不符合站点的复杂度要求。');
}
module.exports = { encryptPassword, validatePassword };
