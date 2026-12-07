<script setup lang="ts">
import { ref, type PropType } from 'vue';
import dayjs from 'dayjs';
import { queryInterviewQuestion, createInterviewQuestion, updateInterviewQuestion, deleteInterviewQuestion } from '@/api/interaction';
import DialogForm from '@/components/DialogForm.vue';
import LabelTip from '@/components/LabelTip.vue';

defineOptions({
  name: 'InterviewQuestionForm',
});
// 提问的查看、修改与线下录入（电话、来信等）：修改只改提问人和提问内容，审核、答复走“审核”
const props = defineProps({
  modelValue: { type: Boolean, required: true },
  beanId: { type: String, default: null },
  beanIds: { type: Array as PropType<string[]>, required: true },
  interviewId: { type: String, required: true },
});
defineEmits({ 'update:modelValue': null, finished: null });
const focus = ref<any>();
const values = ref<any>({});
</script>

<template>
  <dialog-form
    v-model:values="values"
    :name="$t('interviewQuestion.title')"
    :query-bean="queryInterviewQuestion"
    :create-bean="createInterviewQuestion"
    :update-bean="updateInterviewQuestion"
    :delete-bean="deleteInterviewQuestion"
    :bean-id="beanId"
    :bean-ids="beanIds"
    :focus="focus"
    :init-values="() => ({ interviewId: props.interviewId, name: '', text: '' })"
    :to-values="(bean) => ({ ...bean })"
    :model-value="modelValue"
    :addable="false"
    perms="interviewQuestion"
    @update:model-value="(event) => $emit('update:modelValue', event)"
    @finished="() => $emit('finished')"
  >
    <template #default="{ isEdit }">
      <el-alert v-if="!isEdit" :title="$t('interviewQuestion.offline.tip')" type="info" :closable="false" class="mb-4" />
      <el-form-item prop="name" :rules="{ required: true, message: () => $t('v.required') }">
        <template #label><label-tip message="interviewQuestion.name" /></template>
        <el-input ref="focus" v-model="values.name" maxlength="50"></el-input>
      </el-form-item>
      <el-form-item prop="text" :rules="{ required: true, message: () => $t('v.required') }">
        <template #label><label-tip message="interviewQuestion.text" /></template>
        <el-input v-model="values.text" type="textarea" :rows="5" maxlength="1000" show-word-limit></el-input>
      </el-form-item>
      <template v-if="isEdit">
        <el-form-item>
          <template #label><label-tip message="interviewQuestion.created" /></template>
          {{ values.created ? dayjs(values.created).format('YYYY-MM-DD HH:mm:ss') : '' }}
        </el-form-item>
        <el-form-item>
          <template #label><label-tip message="interviewQuestion.user" help /></template>
          {{ values.user?.username ?? '' }}
        </el-form-item>
        <el-form-item>
          <template #label><label-tip message="interviewQuestion.ip" /></template>
          {{ values.ip }}
        </el-form-item>
      </template>
    </template>
  </dialog-form>
</template>
