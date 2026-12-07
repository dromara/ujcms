<script setup lang="ts">
import { ref } from 'vue';
import { Lock } from '@element-plus/icons-vue';
import { useRoute } from 'vue-router';
import { sm2Encrypt } from '@/utils/sm';
import { externalLoginHref } from '@/utils/externalLogin';
import { settlePasswordConfirm } from '@/utils/request';
import { confirmPassword, queryClientPublicKey, queryIsDisplayCaptcha } from '@/api/login';
import { useAppStateStore } from '@/stores/appStateStore';
import { currentUser } from '@/stores/useCurrentUser';
import CaptchaWidget from '@/components/CaptchaWidget.vue';

// 敏感操作的再次验证。给别人重置密码、分配角色和权限、修改安全设置、在模板和文件管理里写文件、恢复备份这类操作，
// 要求最近验证过密码（默认 30 分钟之内）。超过了，后端把请求挡回，request.ts 打开这个框；验证通过后它把原来的
// 请求重发一次，操作照常完成。挂在 App.vue 下，由 appState.confirmBoxDisplay 驱动。
// 取消时原来的请求失败，页面留在原处。
defineOptions({
  name: 'ConfirmPasswordDialog',
});

const appState = useAppStateStore();
const route = useRoute();
const form = ref<any>();
const focus = ref<any>();
const bean = ref<any>({});
const error = ref<string>();
const buttonLoading = ref<boolean>(false);
// 与登录共用一个 IP 失败计数：达到“IP验证码次数”后这里也要人机验证
const isDisplayCaptcha = ref<boolean>(false);
const captchaWidget = ref<InstanceType<typeof CaptchaWidget>>();

const fetchIsDisplayCaptcha = async () => {
  isDisplayCaptcha.value = await queryIsDisplayCaptcha();
  if (isDisplayCaptcha.value) {
    captchaWidget.value?.refresh();
  }
};

const handleOpened = () => {
  form.value.resetFields();
  error.value = undefined;
  focus.value?.focus();
  fetchIsDisplayCaptcha();
};

// 单点登录的账号没有本地密码：用外部登录重新登录一次，新的会话即在验证的窗口之内（要离开当前页面）
const goExternalLogin = () => {
  if (currentUser.externalLogin) {
    window.location.href = externalLoginHref(currentUser.externalLogin, route.fullPath);
  }
};

const handleSubmit = () => {
  form.value.validate(async (valid: boolean) => {
    if (!valid) return;
    buttonLoading.value = true;
    try {
      let answer: { captcha?: string; captchaToken?: string } = {};
      if (isDisplayCaptcha.value) {
        try {
          answer = (await captchaWidget.value?.answer()) ?? {};
        } catch (e: any) {
          // 可见题未完成：组件已高亮，提示后留在对话框
          error.value = e?.message;
          return;
        }
      }
      const publicKey = await queryClientPublicKey();
      const data = await confirmPassword({ password: sm2Encrypt(bean.value.password, publicKey), ...answer });
      // 验证失败，显示错误信息。题目已被这次提交用掉，按最新的失败次数重新出题
      if (data.status !== 0) {
        error.value = data.message;
        bean.value.password = '';
        fetchIsDisplayCaptcha();
        return;
      }
      settlePasswordConfirm(true);
    } finally {
      buttonLoading.value = false;
    }
  });
};
</script>

<template>
  <el-dialog
    :title="$t('confirmPassword.title')"
    :model-value="appState.confirmBoxDisplay"
    width="420px"
    :close-on-click-modal="false"
    @update:model-value="(visible: boolean) => !visible && settlePasswordConfirm(false)"
    @opened="handleOpened"
  >
    <el-form ref="form" :model="bean">
      <el-alert v-if="error" :title="error" type="error" class="mb-3" :closable="false" show-icon />
      <p class="mb-3 text-sm text-gray-regular">{{ $t('confirmPassword.tip') }}</p>
      <p class="mb-3 text-sm text-gray-regular">{{ currentUser.username }}</p>
      <el-form-item prop="password" :rules="[{ required: true, message: () => $t('v.required') }]">
        <el-input ref="focus" v-model="bean.password" type="password" name="password" maxlength="64" :placeholder="$t('password')" :prefix-icon="Lock" show-password />
      </el-form-item>
      <el-form-item v-if="isDisplayCaptcha" class="captcha">
        <captcha-widget ref="captchaWidget" />
      </el-form-item>
      <div class="text-right">
        <el-button v-if="currentUser.externalLogin" @click="() => goExternalLogin()">{{ currentUser.externalLogin.label || $t('login.external') }}</el-button>
        <el-button @click="() => settlePasswordConfirm(false)">{{ $t('cancel') }}</el-button>
        <el-button :loading="buttonLoading" type="primary" native-type="submit" @click.prevent="handleSubmit">{{ $t('confirmPassword.submit') }}</el-button>
      </div>
    </el-form>
  </el-dialog>
</template>

<style lang="scss" scoped>
:deep(.captcha .el-form-item__content) {
  display: block;
}
</style>
