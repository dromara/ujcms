const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const { wxmlToJs, wxssToJs } = require('miniprogram-compiler');
const root = path.resolve(__dirname, '../miniprogram');
function files(dir) {
  return fs
    .readdirSync(dir, { withFileTypes: true })
    .flatMap((entry) => (entry.isDirectory() ? files(path.join(dir, entry.name)) : [path.join(dir, entry.name)]));
}
const all = files(root);
for (const file of all) {
  if (file.endsWith('.json')) JSON.parse(fs.readFileSync(file, 'utf8'));
  if (file.endsWith('.js')) new vm.Script(fs.readFileSync(file, 'utf8'), { filename: file });
}
const app = JSON.parse(fs.readFileSync(path.join(root, 'app.json'), 'utf8'));
for (const page of app.pages) {
  for (const extension of ['js', 'json', 'wxml', 'wxss']) {
    if (!fs.existsSync(path.join(root, page + '.' + extension))) throw new Error('Missing page file: ' + page + '.' + extension);
  }
}
const project = JSON.parse(fs.readFileSync(path.join(root, '../project.config.json'), 'utf8'));
if (!/^(touristappid|wx[0-9a-f]{16})$/.test(project.appid)) throw new Error('Unexpected AppID: ' + project.appid);
for (const tab of app.tabBar.list) if (!app.pages.includes(tab.pagePath)) throw new Error('Unregistered tab route');
for (const file of all.filter((file) => file.endsWith('.json'))) {
  const config = JSON.parse(fs.readFileSync(file, 'utf8'));
  for (const component of Object.values(config.usingComponents || {})) {
    const target = component.startsWith('/') ? path.join(root, component) : path.resolve(path.dirname(file), component);
    if (!fs.existsSync(target + '.json')) throw new Error('Missing component: ' + component);
  }
}
// Official WeChat compilers catch WXML expressions and unsupported WXSS selectors.
for (const [name, compile] of [
  ['WXML', wxmlToJs],
  ['WXSS', wxssToJs],
]) {
  const result = compile(root);
  if (!result || typeof result !== 'string') throw new Error(name + ' compilation failed');
  new vm.Script('(function (global) {\n' + result + '\n})');
  console.log(name + ' compilation passed.');
}
console.log('Validated ' + app.pages.length + ' pages, components, routes, JavaScript and JSON.');
