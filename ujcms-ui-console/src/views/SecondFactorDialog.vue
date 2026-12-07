<script setup lang="ts">
import { computed, onBeforeUnmount, ref } from 'vue';
import { Cellphone, Key } from '@element-plus/icons-vue';
import { useI18n } from 'vue-i18n';
import QRCode from 'qrcode';
import { sendSecondFactorCode, setupSecondFactorTotp } from '@/api/login';
import { verifySecondFactor } from '@/stores/useCurrentUser';

// 双因子登录第二步。口令已通过（登录接口返回 status 1020 与 mfaToken）后打开，验证方式由登录接口给出：
// - sms：验证码发往账号登记的手机号码，用户不输入号码，只看到脱敏提示；打开即自动发送。
// - totp：输入手机上验证器 App 显示的 6 位动态口令。账号还没有登记验证器时（setupRequired）先登记：
//   取一个新的密钥、显示二维码，用户扫码后输入 App 上的口令，输对即登记完成并登录。
defineOptions({
  name: 'SecondFactorDialog',
});
const props = defineProps({
  modelValue: { type: Boolean, required: true },
  mfaToken: { type: String, default: '' },
  maskedMobile: { type: String, default: '' },
  method: { type: String, default: 'sms' },
  setupRequired: { type: Boolean, default: false },
});
// success: 登录完成，参数为令牌结果；expired: 挑战令牌失效，需回到用户名密码一步
const emit = defineEmits({ 'update:modelValue': null, success: null, expired: null });

/** 后端状态码：双因子挑战令牌无效或已过期 */
const STATUS_SECOND_FACTOR_EXPIRED = 1021;
/** 动态口令的位数 */
const TOTP_DIGITS = 6;

const { t } = useI18n();
const form = ref<any>();
const focus = ref<any>();
const bean = ref<any>({});
const error = ref<string>();
const mobile = ref<string>('');
const shortMessageId = ref<string>();
const codeLength = ref<number>(6);
const sending = ref<boolean>(false);
const buttonLoading = ref<boolean>(false);
const cooldown = ref<number>(0);
let cooldownTimer: ReturnType<typeof setInterval> | undefined;

const isTotp = computed<boolean>(() => props.method === 'totp');
// 登记用的密钥和二维码：只在这一次登记里显示，关闭对话框即丢弃
const setupLoading = ref<boolean>(false);
const totpSecret = ref<string>('');
const totpQrcode = ref<string>('');
// 密钥四个字符一组，便于无法扫码时照着输入
const totpSecretText = computed<string>(() => totpSecret.value.replace(/(.{4})/g, '$1 ').trim());

const stopCooldown = () => {
  if (cooldownTimer != null) {
    clearInterval(cooldownTimer);
    cooldownTimer = undefined;
  }
};

const startCooldown = (seconds: number) => {
  stopCooldown();
  cooldown.value = seconds;
  cooldownTimer = setInterval(() => {
    cooldown.value -= 1;
    if (cooldown.value <= 0) {
      stopCooldown();
    }
  }, 1000);
};

onBeforeUnmount(stopCooldown);

const handleExpired = () => {
  emit('update:modelValue', false);
  emit('expired');
};

const sendCode = async () => {
  sending.value = true;
  try {
    const data = await sendSecondFactorCode(props.mfaToken);
    if (data.status === STATUS_SECOND_FACTOR_EXPIRED) {
      handleExpired();
      return;
    }
    if (data.status !== 0) {
      error.value = data.message;
      return;
    }
    error.value = undefined;
    shortMessageId.value = data.result.shortMessageId;
    mobile.value = data.result.maskedMobile;
    codeLength.value = data.result.codeLength;
    startCooldown(data.result.cooldownSeconds);
  } finally {
    sending.value = false;
  }
};

// 开始登记：每次都换一个新的密钥，此前显示过的二维码作废
const setupTotp = async () => {
  setupLoading.value = true;
  try {
    const data = await setupSecondFactorTotp(props.mfaToken);
    if (data.status === STATUS_SECOND_FACTOR_EXPIRED) {
      handleExpired();
      return;
    }
    if (data.status !== 0) {
      error.value = data.message;
      return;
    }
    error.value = undefined;
    totpSecret.value = data.result.secret;
    totpQrcode.value = await QRCode.toDataURL(data.result.uri, { width: 176, margin: 1, errorCorrectionLevel: 'M' });
  } finally {
    setupLoading.value = false;
  }
};

const clearSetup = () => {
  totpSecret.value = '';
  totpQrcode.value = '';
};

const handleOpened = () => {
  form.value.resetFields();
  error.value = undefined;
  shortMessageId.value = undefined;
  mobile.value = props.maskedMobile;
  stopCooldown();
  cooldown.value = 0;
  clearSetup();
  focus.value?.focus();
  if (!isTotp.value) {
    codeLength.value = 6;
    sendCode();
    return;
  }
  codeLength.value = TOTP_DIGITS;
  if (props.setupRequired) {
    setupTotp();
  }
};

const handleClosed = () => {
  stopCooldown();
  clearSetup();
};

const handleSubmit = () => {
  form.value.validate(async (valid: boolean) => {
    if (!valid) return;
    // 验证码尚未发送成功（如短信平台失败）：没有可校验的短信，提示先获取验证码
    if (!isTotp.value && shortMessageId.value == null) {
      error.value = error.value ?? t('getShortMessage');
      return;
    }
    buttonLoading.value = true;
    try {
      const data = await verifySecondFactor({ mfaToken: props.mfaToken, shortMessageId: isTotp.value ? undefined : shortMessageId.value, code: bean.value.code });
      if (data.status === STATUS_SECOND_FACTOR_EXPIRED) {
        handleExpired();
        return;
      }
      if (data.status !== 0) {
        error.value = data.message;
        bean.value.code = '';
        focus.value?.focus();
        return;
      }
      // 先通知登录完成、再关闭：父组件据此区分“登录成功后关闭”与“用户取消”
      emit('success', data.result);
      emit('update:modelValue', false);
    } finally {
      buttonLoading.value = false;
    }
  });
};
</script>

<template>
  <el-dialog
    :title="isTotp && setupRequired ? $t('secondFactor.totp.setupTitle') : $t('secondFactor.title')"
    :model-value="modelValue"
    width="480px"
    :close-on-click-modal="false"
    @update:model-value="(event) => $emit('update:modelValue', event)"
    @opened="handleOpened"
    @closed="handleClosed"
  >
    <el-form ref="form" :model="bean">
      <el-alert v-if="error" :title="error" type="error" class="mb-3" :closable="false" show-icon />
      <template v-if="isTotp">
        <!-- 首次登记：扫码绑定验证器 App -->
        <div v-if="setupRequired" v-loading="setupLoading" class="mb-4">
          <p class="text-sm text-gray-regular">{{ $t('secondFactor.totp.setupIntro') }}</p>
          <ol class="mt-2 pl-5 list-decimal text-sm text-gray-regular space-y-1">
            <li>{{ $t('secondFactor.totp.stepInstall') }}</li>
            <li>{{ $t('secondFactor.totp.stepScan') }}</li>
            <li>{{ $t('secondFactor.totp.stepEnter') }}</li>
          </ol>
          <div v-if="totpQrcode" class="mt-3 flex items-center gap-4">
            <img :src="totpQrcode" :alt="$t('secondFactor.totp.qrcode')" width="176" height="176" class="shrink-0 rounded border border-gray-200" />
            <div class="min-w-0 text-sm">
              <p class="text-gray-secondary">{{ $t('secondFactor.totp.manual') }}</p>
              <p class="mt-1 font-mono break-all text-gray-primary select-all">{{ totpSecretText }}</p>
            </div>
          </div>
        </div>
        <p v-else class="mb-3 text-sm text-gray-regular">{{ $t('secondFactor.totp.prompt') }}</p>
      </template>
      <template v-else>
        <p v-if="sending" class="mb-3 text-sm text-gray-regular">{{ $t('secondFactor.sending') }}</p>
        <!-- 只有确实发出了验证码才提示“已发送至”；发送失败时由上方错误提示说明原因 -->
        <p v-else-if="shortMessageId != null" class="mb-3 text-sm text-gray-regular">{{ $t('secondFactor.sentTo', { mobile }) }}</p>
      </template>
      <el-form-item prop="code" :rules="[{ required: true, message: () => $t('v.required') }]">
        <el-input
          ref="focus"
          v-model="bean.code"
          name="code"
          autocomplete="one-time-code"
          inputmode="numeric"
          :maxlength="isTotp ? TOTP_DIGITS + 1 : codeLength"
          :placeholder="isTotp ? $t('secondFactor.totp.code') : $t('shortMessage')"
          :prefix-icon="isTotp ? Key : Cellphone"
        >
          <template v-if="!isTotp" #append>
            <el-button :disabled="sending || cooldown > 0" @click="() => sendCode()">
              {{ cooldown > 0 ? $t('secondFactor.resendIn', { seconds: cooldown }) : $t('getShortMessage') }}
            </el-button>
          </template>
        </el-input>
      </el-form-item>
      <div>
        <el-button :loading="buttonLoading" :disabled="isTotp && setupRequired && !totpQrcode" type="primary" native-type="submit" class="w-full" @click.prevent="handleSubmit">
          {{ isTotp && setupRequired ? $t('secondFactor.totp.confirm') : $t('login') }}
        </el-button>
      </div>
      <p class="mt-3 text-xs text-gray-secondary">{{ isTotp ? $t(setupRequired ? 'secondFactor.totp.setupHelp' : 'secondFactor.totp.help') : $t('secondFactor.help') }}</p>
    </el-form>
  </el-dialog>
</template>
