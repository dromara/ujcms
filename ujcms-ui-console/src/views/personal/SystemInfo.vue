<script setup lang="ts">
import { computed, toRefs, watch, ref, shallowRef } from 'vue';
import { useI18n } from 'vue-i18n';
import echarts, { type ECOption } from '@/utils/echarts';
import { querySystemInfo } from '@/api/personal';
import { currentUser } from '@/stores/useCurrentUser';
import LabelTip from '@/components/LabelTip.vue';

defineOptions({
  name: 'SystemInfo',
});
const props = defineProps({ modelValue: { type: Boolean, required: true } });
defineEmits({ 'update:modelValue': null });

const { t, n } = useI18n();
const { modelValue: visible } = toRefs(props);
const loading = ref<boolean>(false);
const values = ref<any>({});
const title = import.meta.env.VITE_APP_NAME || 'UJCMS';
// 与供方联络的途径（GB/T 25000.51 5.3.11.2）：与用户手册首页“遇到问题”一节写的相同
const SUPPORT = {
  website: 'https://www.ujcms.com',
  phone: '0791-85271700',
  email: 'ujcms@foxmail.com',
  docs: 'https://docs.ujcms.com',
};
// 社区版的开源仓库：装上社区版用起来的人才是请 Star 的对象，只在这里放一个链接，不弹窗。
// 商业版不显示；演示站的只读账号也不显示（演示站只把访客引到售前）
const REPOSITORY = 'https://gitee.com/dromara/ujcms';
const showRepository = computed(() => currentUser.commercialTier === 0 && !currentUser.readOnlyDemo);

const memoryChart = shallowRef<HTMLElement>();

const initMemoryChart = () => {
  const option: ECOption = {
    tooltip: { trigger: 'item', valueFormatter: (value: any) => `${n(Number(value))} MB` },
    series: [
      {
        name: t('systemInfo.memory'),
        type: 'pie',
        radius: ['52%', '92%'],
        avoidLabelOverlap: false,
        itemStyle: { borderRadius: 4, borderColor: '#fff', borderWidth: 2 },
        label: { show: false },
        emphasis: { label: { show: false } },
        labelLine: { show: false },
        data: [
          { value: values.value.usedMemory, name: t('systemInfo.usedMemory') },
          { value: values.value.freeMemory, name: t('systemInfo.freeMemory') },
          { value: values.value.remainingMemory, name: t('systemInfo.remainingMemory'), itemStyle: { color: '#ccc' } },
        ],
      },
    ],
  };

  const chartDom = memoryChart.value;
  if (chartDom == null) {
    return;
  }
  let chart = echarts.getInstanceByDom(chartDom);
  if (chart == null) {
    chart = echarts.init(chartDom);
  }
  chart.setOption(option);
};

watch(visible, async () => {
  if (visible.value) {
    loading.value = true;
    try {
      values.value = await querySystemInfo();
    } finally {
      loading.value = false;
    }
    initMemoryChart();
  }
});
</script>

<template>
  <el-dialog :title="$t('menu.personal.homepage.systemInfo')" :model-value="modelValue" :width="768" top="5vh" @update:model-value="(event) => $emit('update:modelValue', event)">
    <el-form v-loading="loading" :model="values" label-width="150px" label-position="right">
      <el-row>
        <el-col :span="24">
          <el-form-item :label="title + $t('systemInfo.version')">
            <el-input :value="values.version" :readonly="true"></el-input>
          </el-form-item>
        </el-col>
        <el-col :span="24">
          <el-form-item :label="$t('systemInfo.os')">
            <el-input :value="[values.osName, values.osArch, values.osVersion].join(', ')" :readonly="true"></el-input>
          </el-form-item>
        </el-col>
        <el-col :span="24">
          <el-form-item :label="$t('systemInfo.java')">
            <el-input :value="[values.javaRuntimeName, values.javaRuntimeVersion, values.javaVendor].join(', ')" :readonly="true"></el-input>
          </el-form-item>
        </el-col>
        <el-col :span="24">
          <el-form-item :label="$t('systemInfo.javaVm')">
            <el-input :value="[values.javaVmName, values.javaVmVersion, values.javaVmVendor].join(', ')" :readonly="true"></el-input>
          </el-form-item>
        </el-col>
        <el-col :span="24">
          <el-form-item :label="$t('systemInfo.userName')">
            <el-input :value="values.userName" :readonly="true"></el-input>
          </el-form-item>
        </el-col>
        <el-col :span="24">
          <el-form-item :label="$t('systemInfo.userDir')">
            <el-input :value="values.userDir" :readonly="true"></el-input>
          </el-form-item>
          <el-form-item :label="$t('systemInfo.javaIoTmpdir')">
            <el-input :value="values.javaIoTmpdir" :readonly="true"></el-input>
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item>
            <template #label><label-tip message="systemInfo.upDays" help /></template>
            <el-input :value="values.upDays" :readonly="true" input-style="text-align: right">
              <template #append>{{ $t('systemInfo.upDays.unit') }}</template>
            </el-input>
          </el-form-item>
          <el-form-item>
            <template #label><label-tip message="systemInfo.maxMemory" help /></template>
            <el-input :value="$n(Number(values.maxMemory ?? 0))" :readonly="true" input-style="text-align: right"><template #append>MB</template></el-input>
          </el-form-item>
          <el-form-item>
            <template #label><label-tip message="systemInfo.totalMemory" help /></template>
            <el-input :value="$n(Number(values.totalMemory ?? 0))" :readonly="true" input-style="text-align: right"><template #append>MB</template></el-input>
          </el-form-item>
          <el-form-item>
            <template #label><label-tip message="systemInfo.usedMemory" /></template>
            <el-input :value="$n(Number(values.usedMemory ?? 0))" :readonly="true" input-style="text-align: right"><template #append>MB</template></el-input>
          </el-form-item>
          <el-form-item>
            <template #label><label-tip message="systemInfo.freeMemory" help /></template>
            <el-input :value="$n(Number(values.freeMemory ?? 0))" :readonly="true" input-style="text-align: right"><template #append>MB</template></el-input>
          </el-form-item>
          <el-form-item>
            <template #label><label-tip message="systemInfo.availableMemory" help /></template>
            <el-input :value="$n(Number(values.availableMemory ?? 0))" :readonly="true" input-style="text-align: right"><template #append>MB</template></el-input>
          </el-form-item>
        </el-col>
        <el-col :span="12" class="flex items-center justify-center">
          <div ref="memoryChart" class="w-60 h-60"></div>
        </el-col>
      </el-row>
      <el-divider content-position="left">{{ $t('systemInfo.support') }}</el-divider>
      <el-row>
        <el-col :span="12">
          <el-form-item :label="$t('systemInfo.support.supplier')">{{ $t('systemInfo.support.supplierName') }}</el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item :label="$t('systemInfo.support.website')">
            <a :href="SUPPORT.website" target="_blank" rel="noopener" class="text-primary hover:underline">{{ SUPPORT.website }}</a>
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item :label="$t('systemInfo.support.phone')">{{ SUPPORT.phone }}</el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item :label="$t('systemInfo.support.email')">
            <a :href="`mailto:${SUPPORT.email}`" class="text-primary hover:underline">{{ SUPPORT.email }}</a>
          </el-form-item>
        </el-col>
        <el-col :span="24">
          <el-form-item :label="$t('systemInfo.support.docs')">
            <a :href="SUPPORT.docs" target="_blank" rel="noopener" class="text-primary hover:underline">{{ SUPPORT.docs }}</a>
          </el-form-item>
        </el-col>
        <el-col v-if="showRepository" :span="24">
          <el-form-item :label="$t('systemInfo.support.repository')">
            <a :href="REPOSITORY" target="_blank" rel="noopener" class="text-primary hover:underline">{{ REPOSITORY }}</a>
            <span class="ml-3 text-gray-secondary">{{ $t('systemInfo.support.star') }}</span>
          </el-form-item>
        </el-col>
      </el-row>
    </el-form>
  </el-dialog>
</template>
