import { createApp } from 'vue';
import { createPinia } from 'pinia';
import { ElRow } from 'element-plus';
import piniaPluginPersistedstate from 'pinia-plugin-persistedstate';
import { removeLegacyTokens } from '@/utils/auth';
import { installSelectionGuard } from '@/utils/selectionGuard';
import { useSysConfigStore } from '@/stores/sysConfigStore';
import App from './App.vue';
import router from './router';
import i18n, { loadLocaleMessages } from './i18n';
import '@/permission';

import '@/styles/tailwind.scss';
import '@/styles/index.scss';

async function bootstrap() {
  // 先装载当前语言的词条，再安装路由与挂载应用：app.use(router) 会立即发起首次导航并执行 permission.ts 的守卫
  // （其中调用 t() 设置页面标题），配置初始化的错误提示同样依赖词条。
  await loadLocaleMessages();
  // 旧版本留在脚本可读的 Cookie 里的令牌已经没有用处，清除掉。现在登录凭据在 HttpOnly 的会话 Cookie 里，
  // 会话的续期和闲置超时都由服务端负责，控制台没有刷新令牌的定时器
  removeLegacyTokens();
  // 空文本框双击/三击时阻止选区扩散到文本框之外
  installSelectionGuard();

  const pinia = createPinia().use(piniaPluginPersistedstate);
  const app = createApp(App)
    .use(router)
    .use(pinia)
    // tinymce 对话框的层级太低，必须调低 ElementPlus 的 对话框层级（默认为2000）
    // .use(ElementPlus, { zIndex: 500 })
    .use(i18n);
  // draggable 的 tag 属性使用了 ElRow，属于动态加载组件，在按需加载的情况下，必须全局注册才可使用
  app.component('ElRow', ElRow);
  app.mount('#app');

  // 初始化系统配置
  useSysConfigStore().initConfig();
}

bootstrap();
