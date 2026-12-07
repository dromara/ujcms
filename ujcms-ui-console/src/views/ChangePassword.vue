<script setup lang="ts">
import { ref, onMounted } from 'vue';
import { sm2Encrypt } from '@/utils/sm';
import { useSysConfigStore } from '@/stores/sysConfigStore';
import { queryClientPublicKey, updatePassword } from '@/api/login';

// 登录时被要求先修改密码（首次登录强制改密、密码已过期）。口令刚在登录时核对过，登录接口给了一个修改密码的凭据
// （changeToken，10 分钟内有效，只能用一次），这里只输入新密码，凭它提交，不再输一次原密码。
// 已登录的人修改自己的密码用的是个人设置里的 PasswordForm。
defineOptions({
  name: 'ChangePassword',
});
const props = defineProps({
  modelValue: { type: Boolean, required: true },
  username: { type: String, default: '' },
  changeToken: { type: String, default: '' },
  reason: { type: String, default: '' },
});
const emit = defineEmits({ 'update:modelValue': null, success: null });
const sysConfig = useSysConfigStore();
const values = ref<any>({});
const form = ref<any>();
const focus = ref<any>();
const loading = ref<boolean>(false);
const buttonLoading = ref<boolean>(false);
const publicKey = ref<string>('');
const error = ref<string>();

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
      const data = await updatePassword({ changeToken: props.changeToken, newPassword });
      // 修改失败，显示错误信息。凭据失效（超过 10 分钟、已经用过）时提示重新登录
      if (data.status !== 0) {
        error.value = data.message;
        return;
      }
      error.value = undefined;
      // resetFields 会清空 values，需先保留新口令，供父组件改密后自动登录
      const newPasswordRaw = values.value.newPassword;
      form.value.resetFields();
      emit('update:modelValue', false);
      // 改密成功后交由父组件处理后续（用新口令自动登录，或提示重新登录）
      emit('success', { password: newPasswordRaw });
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
        form.resetFields();
        error = undefined;
        focus?.focus();
      }
    "
  >
    <el-form ref="form" v-loading="loading" :model="values" label-width="150px" label-position="right">
      <el-alert v-if="reason" :title="reason" type="warning" class="mb-3" :closable="false" show-icon />
      <el-alert v-if="error" :title="error" type="error" class="mb-3" :closable="false" show-icon />
      <el-form-item :label="$t('user.username')">
        <el-input :model-value="props.username" disabled></el-input>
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
      <div>
        <el-button :loading="buttonLoading" type="primary" native-type="submit" @click.prevent="handleSubmit">{{ $t('submit') }}</el-button>
      </div>
    </el-form>
  </el-dialog>
</template>
