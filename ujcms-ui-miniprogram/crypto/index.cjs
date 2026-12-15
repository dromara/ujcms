const sm2 = require('sm-crypto/src/sm2');
const random = require('./random.cjs');
module.exports = function encrypt(password, publicKey, entropy) {
  random.seed(entropy);
  try {
    const hex = '04' + sm2.doEncrypt(password, publicKey.trim().replace(/^"|"$/g, ''), 1);
    return Uint8Array.from(hex.match(/.{2}/g).map((byte) => parseInt(byte, 16))).buffer;
  } finally {
    random.clear();
  }
};
