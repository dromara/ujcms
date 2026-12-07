<script setup lang="ts">
import { onMounted, ref, watchEffect } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import type { LocationQueryValue } from 'vue-router';
import { useI18n } from 'vue-i18n';
import { User, Lock } from '@element-plus/icons-vue';
import { sm2Encrypt } from '@/utils/sm';
import { queryClientPublicKey, queryIsDisplayCaptcha } from '@/api/login';
import { consumeSkipAutoRedirect, externalLoginHref } from '@/utils/externalLogin';
import type { ExternalLogin } from '@/utils/externalLogin';
import { currentUser, fetchCurrentUser, login } from '@/stores/useCurrentUser';
import CaptchaWidget from '@/components/CaptchaWidget.vue';
import ChangePassword from '@/views/ChangePassword.vue';
import SecondFactorDialog from '@/views/SecondFactorDialog.vue';

const { t } = useI18n();
const form = ref<any>();
const bean = ref<any>({});
const focus = ref<any>();
const isDisplayCaptcha = ref<boolean>(false);
// 共用的人机验证组件（/static/captcha.js）：按全局设置出滑块 / 字符 / 厂商题，答案在登录时取
const captchaWidget = ref<InstanceType<typeof CaptchaWidget>>();
const error = ref<string>();
const buttonLoading = ref<boolean>(false);
const redirect = ref<string | null>();
const route = useRoute();
const router = useRouter();
const title = import.meta.env.VITE_APP_NAME || 'UJCMS';
const envMode = import.meta.env.MODE;

const changePasswordVisible = ref<boolean>(false);
const passwordChangeReason = ref<string>('');
// 须先修改密码时登录接口给的凭据：凭它提交新密码，不用再输一次原密码
const changeToken = ref<string>('');
// 双因子登录第二步：口令通过后，登录接口返回 status 1020 及挑战令牌、脱敏手机号码
const STATUS_SECOND_FACTOR_REQUIRED = 1020;
const secondFactorVisible = ref<boolean>(false);
const mfaToken = ref<string>('');
const maskedMobile = ref<string>('');
// 验证方式（sms 短信验证码 / totp 动态口令），以及账号是否还要先登记动态口令
const mfaMethod = ref<string>('sms');
const mfaSetupRequired = ref<boolean>(false);
// 外部登录（单点登录）入口：后端配置了 ujcms.external-login.console-login-url 时显示按钮；
// 配置为自动跳转时直接转过去，地址带 ?local 时（#/login?local）仍留在本地登录表单
const externalLogin = ref<ExternalLogin>();

if (envMode === 'development') {
  bean.value = { username: 'admin', password: 'password' };
}
// 需要验证码时组件挂载即出题；已挂载时换一题（登录失败会消费令牌）
const fetchIsDisplayCaptcha = async () => {
  isDisplayCaptcha.value = await queryIsDisplayCaptcha();
  if (isDisplayCaptcha.value) {
    captchaWidget.value?.refresh();
  }
};

const goExternalLogin = () => {
  if (externalLogin.value) {
    location.href = externalLoginHref(externalLogin.value, redirect.value);
  }
};

// 外部登录入口随 /env/backend-state 下发，路由守卫进入登录页之前已经取过（permission.ts），这里直接用
const fetchExternalLogin = () => {
  const skip = consumeSkipAutoRedirect();
  externalLogin.value = currentUser.externalLogin ? { ...currentUser.externalLogin } : undefined;
  if (externalLogin.value?.autoRedirect && route.query.local === undefined && !skip) {
    goExternalLogin();
  }
};

onMounted(async () => {
  focus.value.focus();
  focus.value.select();
  fetchExternalLogin();
  fetchIsDisplayCaptcha();
});

watchEffect(() => {
  redirect.value = route.query.redirect as LocationQueryValue;
});

// 登录完成（直接登录成功，或第二因子验证通过）
let loggedIn = false;
const finishLogin = async (result: any) => {
  // 登录凭据在服务端写入的会话 Cookie 里。接口说登录成功了，再问一次当前用户：问不到，说明浏览器没有收下这个 Cookie
  // ——站点开启了 HTTPS 加固（Cookie 带 Secure），而现在是用 HTTP 地址访问的。说清楚原因，不要悄悄回到登录页
  if (!(await fetchCurrentUser())) {
    error.value = t('login.cookieNotStored');
    fetchIsDisplayCaptcha();
    return;
  }
  loggedIn = true;
  if (result?.remainingDays != null) {
    ElMessageBox.alert(t('passwordRemaingDays', { remainingDays: result.remainingDays }), { type: 'warning' });
  }
  if (redirect.value) {
    router.push(redirect.value);
  } else {
    // 从 403 页面跳转到登录页面时，使用 router.push 会继续回到 403 页面，可能是页面缓存所致
    location.reload();
  }
};

const handleLogin = () => {
  form.value.validate(async (valid: boolean) => {
    if (!valid) return;
    buttonLoading.value = true;
    try {
      let answer: { captcha?: string; captchaToken?: string } = {};
      if (isDisplayCaptcha.value) {
        try {
          answer = (await captchaWidget.value?.answer()) ?? {};
        } catch (e: any) {
          // 可见题未完成：组件已高亮，提示后留在登录页
          error.value = e?.message;
          return;
        }
      }
      const publicKey = await queryClientPublicKey();
      const password = sm2Encrypt(bean.value.password, publicKey);
      const data = await login({ ...bean.value, password, captcha: answer.captcha, captchaToken: answer.captchaToken });
      // 需先修改密码（首次登录强制改密 1010 / 密码已过期 1011）：弹出修改密码对话框，弹窗内提示原因。
      // 口令已经核对过，接口给了一个修改密码的凭据，对话框里只要输入新密码
      if (data.status === 1010 || data.status === 1011) {
        error.value = undefined;
        passwordChangeReason.value = data.message;
        changeToken.value = data.result?.changeToken ?? '';
        changePasswordVisible.value = true;
        return;
      }
      // 口令已通过，还需完成第二因子验证：短信验证码发往账号登记的手机号码，动态口令取自验证器 App（还没有登记的先扫码登记），
      // 都由对话框完成
      if (data.status === STATUS_SECOND_FACTOR_REQUIRED) {
        error.value = undefined;
        mfaToken.value = data.result.mfaToken;
        maskedMobile.value = data.result.maskedMobile ?? '';
        mfaMethod.value = data.result.method ?? 'sms';
        mfaSetupRequired.value = data.result.setupRequired === true;
        secondFactorVisible.value = true;
        return;
      }
      // 登录失败，显示错误信息
      if (data.status !== 0) {
        fetchIsDisplayCaptcha();
        error.value = data.message;
        return;
      }
      await finishLogin(data.result);
    } finally {
      buttonLoading.value = false;
    }
  });
};

// 第二步对话框关闭（取消或挑战令牌失效）：图形验证码已被第一步消耗，需重新获取
const handleSecondFactorClosed = (visible: boolean) => {
  secondFactorVisible.value = visible;
  if (!visible && !loggedIn) {
    fetchIsDisplayCaptcha();
  }
};

const handleSecondFactorExpired = () => {
  error.value = t('secondFactor.expired');
};

// 首次登录强制改密 / 密码过期 改密成功后：用新口令无缝自动登录（开启双因子时会接着弹出第二步对话框）；
// 需要图形验证码时，验证码无法静默重放，提示用户用新口令重新登录。
const handlePasswordChanged = ({ password }: { password: string }) => {
  error.value = undefined;
  if (!isDisplayCaptcha.value) {
    bean.value.password = password;
    handleLogin();
  } else {
    bean.value.password = '';
    ElMessage.success(t('passwordChangedRelogin'));
  }
};
</script>
<template>
  <div class="h-full p-3 bg-gray-100">
    <h3 class="py-5 text-3xl font-bold text-center text-primary">{{ title }}</h3>
    <el-form ref="form" :model="bean" class="mx-auto md:max-w-xs">
      <el-alert v-if="error" :title="error" type="error" class="mb-3" :closable="false" show-icon />
      <el-form-item prop="username" :rules="[{ required: true, message: () => $t('v.required') }]">
        <el-input
          ref="focus"
          v-model="bean.username"
          name="username"
          maxlength="30"
          :placeholder="$t('username')"
          :prefix-icon="User"
          autocomplete="on"
        />
      </el-form-item>
      <el-form-item prop="password" :rules="[{ required: true, message: () => $t('v.required') }]">
        <el-input
          ref="password"
          v-model="bean.password"
          type="password"
          name="password"
          maxlength="64"
          :placeholder="$t('password')"
          :prefix-icon="Lock"
          show-password
        />
      </el-form-item>
      <el-form-item v-if="isDisplayCaptcha" class="captcha">
        <captcha-widget ref="captchaWidget" />
      </el-form-item>
      <div>
        <el-button type="primary" native-type="submit" class="w-full" :loading="buttonLoading" @click.prevent="handleLogin">{{ $t('login') }}</el-button>
      </div>
      <div v-if="externalLogin" class="mt-3">
        <el-button class="w-full" @click.prevent="goExternalLogin">{{ externalLogin.label || $t('login.external') }}</el-button>
      </div>
    </el-form>
    <change-password v-model="changePasswordVisible" :username="bean.username" :change-token="changeToken" :reason="passwordChangeReason" @success="handlePasswordChanged" />
    <second-factor-dialog
      :model-value="secondFactorVisible"
      :mfa-token="mfaToken"
      :masked-mobile="maskedMobile"
      :method="mfaMethod"
      :setup-required="mfaSetupRequired"
      @update:model-value="handleSecondFactorClosed"
      @success="finishLogin"
      @expired="handleSecondFactorExpired"
    />
  </div>
</template>

<style lang="scss" scoped>
:deep(.captcha .el-form-item__content) {
  display: block;
}
</style>
