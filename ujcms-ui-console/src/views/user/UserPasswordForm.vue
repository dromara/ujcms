<script setup lang="ts">
import { ref, toRefs, onMounted } from 'vue';
import { useI18n } from 'vue-i18n';
import { sm2Encrypt } from '@/utils/sm';
import { useSysConfigStore } from '@/stores/sysConfigStore';
import { queryClientPublicKey } from '@/api/login';
import { resetUserTotp, updateUserPassword } from '@/api/user';

defineOptions({
  name: 'UserPasswordForm',
});
const props = defineProps({ modelValue: { type: Boolean, required: true }, beanId: { type: String, default: '-1' }, username: { type: String, default: '' } });
const emit = defineEmits({ 'update:modelValue': null });
const { beanId, username } = toRefs(props);
const { t } = useI18n();
const sysConfig = useSysConfigStore();
const values = ref<any>({});
const form = ref<any>();
const focus = ref<any>();
const loading = ref<boolean>(false);
const buttonLoading = ref<boolean>(false);
const publicKey = ref<string>('');
const totpLoading = ref<boolean>(false);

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
      const newPassword = sm2Encrypt(values.value.newPassword, publicKey.value);
      await updateUserPassword(beanId.value, newPassword);
      form.value.resetFields();
      ElMessage.success(t('success'));
      emit('update:modelValue', false);
    } finally {
      buttonLoading.value = false;
    }
  });
};

// 重置动态口令：用户换了手机、卸载了验证器 App 时由管理员重置，用户下次登录控制台重新登记。
// 只在双因子验证的方式是动态口令时显示；与重置密码是同一个权限
const handleResetTotp = async () => {
  try {
    await ElMessageBox.confirm(t('user.totp.resetConfirm', { username: username.value }), t('user.totp.reset'), { type: 'warning' });
  } catch {
    return;
  }
  totpLoading.value = true;
  try {
    const { result } = await resetUserTotp(beanId.value);
    if (result) {
      ElMessage.success(t('user.totp.resetDone'));
    } else {
      ElMessage.info(t('user.totp.resetNone'));
    }
  } finally {
    totpLoading.value = false;
  }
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
      }
    "
  >
    <el-form ref="form" v-loading="loading" :model="values" label-width="150px" label-position="right">
      <el-form-item prop="username" :label="$t('user.username')">
        <el-input :model-value="username" readonly></el-input>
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
        <el-input ref="focus" v-model="values.newPassword" :maxlength="sysConfig.security.passwordMaxLength" show-password></el-input>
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
      <div class="flex items-center justify-between">
        <el-button :loading="buttonLoading" type="primary" native-type="submit" @click.prevent="handleSubmit">{{ $t('submit') }}</el-button>
        <el-button v-if="sysConfig.security.twoFactor && sysConfig.security.twoFactorMethod === 'totp'" :loading="totpLoading" type="primary" link @click="handleResetTotp">
          {{ $t('user.totp.reset') }}
        </el-button>
      </div>
    </el-form>
  </el-dialog>
</template>
