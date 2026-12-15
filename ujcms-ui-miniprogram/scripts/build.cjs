const esbuild = require('esbuild');
const path = require('node:path');
const fs = require('node:fs');
const root = path.resolve(__dirname, '..');
esbuild
  .build({
    entryPoints: [path.join(root, 'crypto/index.cjs')],
    outfile: path.join(root, 'miniprogram/vendor/sm2.js'),
    bundle: true,
    platform: 'browser',
    format: 'cjs',
    target: 'es2018',
    minify: true,
    legalComments: 'eof',
    plugins: [
      {
        name: 'wechat-secure-random',
        setup(build) {
          // sm-crypto's browser RNG expects synchronous WebCrypto. WeChat supplies
          // asynchronous entropy instead; replace this module at build time with
          // a bounded buffer filled by wx.getRandomValues before each encryption.
          build.onResolve({ filter: /^\.\/rng$/ }, (args) => {
            if (args.importer.replace(/\\/g, '/').endsWith('/sm2/utils.js')) return { path: path.join(root, 'crypto/random.cjs') };
          });
        },
      },
    ],
  })
  .then(() => {
    const licenses = ['sm-crypto', 'jsbn'].map((name) => {
      const packageRoot = path.dirname(require.resolve(name + '/package.json'));
      const file = fs.readdirSync(packageRoot).find((entry) => /^licen[cs]e/i.test(entry));
      return name + '\n' + fs.readFileSync(path.join(packageRoot, file), 'utf8');
    });
    fs.writeFileSync(path.join(root, 'miniprogram/vendor/THIRD_PARTY_LICENSES.txt'), licenses.join('\n\n'));
    console.log('Built native SM2 bundle with WeChat secure entropy.');
  })
  .catch((error) => {
    console.error(error);
    process.exitCode = 1;
  });
