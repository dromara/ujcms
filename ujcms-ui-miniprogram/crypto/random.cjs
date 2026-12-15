let bytes;
let position = 0;
function seed(entropy) {
  bytes = new Uint8Array(entropy);
  position = 0;
}
function clear() {
  if (bytes) bytes.fill(0);
  bytes = undefined;
  position = 0;
}
class SecureRandom {
  nextBytes(target) {
    if (!bytes || position + target.length > bytes.length) throw new Error('安全随机数不足，请重试。');
    for (let i = 0; i < target.length; i += 1) target[i] = bytes[position++];
  }
}
module.exports = { SecureRandom, seed, clear };
