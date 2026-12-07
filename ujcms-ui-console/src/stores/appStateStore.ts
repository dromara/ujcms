import { defineStore } from 'pinia';

export const useAppStateStore = defineStore('ujcmsAppStateStore', {
  state: () => ({
    sidebar: true,
    messageBoxDisplay: false,
    loginBoxDisplay: false,
    // 是否已经取到当前用户：request.ts 据此决定 401 时就地重新登录（保留页面上没保存的内容）还是回登录页。
    // 放在这里而不是直接读 useCurrentUser：那个模块引用了接口层，request.ts 再引用它就成环了
    signedIn: false,
    // 敏感操作的再次验证框（ConfirmPasswordDialog）
    confirmBoxDisplay: false,
    // 命令面板（console-shell D31）：页头胶囊与 ⌘K 共用一个开关，不持久化
    commandPaletteDisplay: false,
  }),
  actions: {
    setSidebar(sidebar: boolean) {
      this.sidebar = sidebar;
    },
    closeSidebar() {
      this.sidebar = false;
    },
    toggleSidebar() {
      this.sidebar = !this.sidebar;
    },
    setMessageBoxDisplay(messageBoxDisplay: boolean) {
      this.messageBoxDisplay = messageBoxDisplay;
    },
    setLoginBoxDisplay(loginBoxDisplay: boolean) {
      this.loginBoxDisplay = loginBoxDisplay;
    },
    setSignedIn(signedIn: boolean) {
      this.signedIn = signedIn;
    },
    setConfirmBoxDisplay(confirmBoxDisplay: boolean) {
      this.confirmBoxDisplay = confirmBoxDisplay;
    },
    setCommandPaletteDisplay(commandPaletteDisplay: boolean) {
      this.commandPaletteDisplay = commandPaletteDisplay;
    },
  },
  persist: {
    pick: ['sidebar'],
    storage: sessionStorage,
  },
});
