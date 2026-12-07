<script setup lang="ts">
import { ref, onMounted } from 'vue';
import { useI18n } from 'vue-i18n';
import { sm2Encrypt } from '@/utils/sm';
import { useSysConfigStore } from '@/stores/sysConfigStore';
import { queryClientPublicKey, queryIsDisplayCaptcha } from '@/api/login';
import CaptchaWidget from '@/components/CaptchaWidget.vue';
import { updatePersonalPassword } from '@/api/personal';
import { reLogin } from '@/stores/useCurrentUser';

defineOptions({
  name: 'PasswordForm',
});
defineProps({ modelValue: { type: Boolean, required: true } });
const emit = defineEmits({ 'update:modelValue': null });
const { t } = useI18n();
const sysConfig = useSysConfigStore();
const values = ref<any>({});
const form = ref<any>();
const focus = ref<any>();
const loading = ref<boolean>(false);
const buttonLoading = ref<boolean>(false);
const publicKey = ref<string>('');
const error = ref<string>();
// 与登录共用一个 IP 失败计数：达到“IP验证码次数”后改密也要人机验证。打开对话框、提交失败后各问一次
const isDisplayCaptcha = ref<boolean>(false);
const captchaWidget = ref<InstanceType<typeof CaptchaWidget>>();
const fetchIsDisplayCaptcha = async () => {
  isDisplayCaptcha.value = await queryIsDisplayCaptcha();
  if (isDisplayCaptcha.value) {
    captchaWidget.value?.refresh();
  }
};

onMounted(async () => {
  loading.value = true;
  try {
    publicKey.value = await queryClientPublicKey();
  } finally {
    loading.value = false;
  }
});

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
      const password = sm2Encrypt(values.value.password, publicKey.value);
      const newPassword = sm2Encrypt(values.value.newPassword, publicKey.value);
      const data = await updatePersonalPassword({ ...values.value, password, newPassword, passwordAgain: undefined, ...answer });

      // 修改失败，显示错误信息。题目已被这次提交用掉，按最新的失败次数重新出题
      if (data.status !== 0) {
        error.value = data.message;
        fetchIsDisplayCaptcha();
        return;
      }
      error.value = undefined;
      form.value.resetFields();
      emit('update:modelValue', false);
      // 改密后这个账号在各处的登录全部结束（这里的会话也是），就地用新密码重新登录
      ElMessage.success(t('changePassword.relogin'));
      reLogin();
    } finally {
      buttonLoading.value = false;
    }
  });
};
</script>

<template>
  <el-dialog
    :title="$t('changePassword')"
    :model-value="modelValue"
    @update:model-value="(event) => $emit('update:modelValue', event)"
    @opened="
      () => {
        focus?.focus();
        form.resetFields();
        fetchIsDisplayCaptcha();
      }
    "
  >
    <el-form ref="form" v-loading="loading" :model="values" label-width="150px" label-position="right">
      <el-alert v-if="error" :title="error" type="error" class="mb-3" :closable="false" show-icon />
      <el-form-item prop="password" :label="$t('user.origPassword')" :rules="[{ required: true, message: () => $t('v.required') }]">
        <el-input ref="focus" v-model="values.password" maxlength="50" show-password></el-input>
      </el-form-item>
      <el-form-item
        prop="newPassword"
        :label="$t('user.newPassword')"
        :rules="[
          { required: true, message: () => $t('v.required') },
          {
            min: sysConfig.security.passwordMinLength,
            max: sysConfig.security.passwordMaxLength,
            message: () => $t('user.error.passwordLength', { min: sysConfig.security.passwordMinLength, max: sysConfig.security.passwordMaxLength }),
          },
          { pattern: new RegExp(sysConfig.security.passwordPattern), message: () => $t(`user.error.passwordPattern.${sysConfig.security.passwordStrength}`) },
        ]"
      >
        <el-input v-model="values.newPassword" :maxlength="sysConfig.security.passwordMaxLength" show-password></el-input>
      </el-form-item>
      <el-form-item
        prop="passwordAgain"
        :label="$t('user.passwordAgain')"
        :rules="[
          { required: true, message: () => $t('v.required') },
          {
            validator: (rule: any, value: any, callback: any) => {
              if (value !== values.newPassword) {
                callback($t('user.error.passwordNotMatch'));
                return;
              }
              callback();
            },
          },
        ]"
      >
        <el-input v-model="values.passwordAgain" maxlength="50" show-password></el-input>
      </el-form-item>
      <el-form-item v-if="isDisplayCaptcha" :label="$t('captcha')">
        <captcha-widget ref="captchaWidget" />
      </el-form-item>
      <div>
        <el-button :loading="buttonLoading" type="primary" native-type="submit" @click.prevent="handleSubmit">{{ $t('submit') }}</el-button>
      </div>
    </el-form>
  </el-dialog>
</template>
