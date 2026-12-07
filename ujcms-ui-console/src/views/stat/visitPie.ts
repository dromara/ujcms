import type { ECOption } from '@/utils/echarts';

/**
 * 访客分析的饼图（设备、操作系统、浏览器、国家、省份）。
 *
 * 饼图缩小并略向右移，给左侧的标签留出空间（标签默认按可用宽度截断，名称在右侧图例里完整列出）；
 * 没有数据时不画灰色空圆和以系列名充数的图例，只在中间显示“暂无数据”。
 */
export const visitPieOption = (name: string, data: { value: number; name: string }[], percent: (value: number) => string, noDataText: string): ECOption => {
  const empty = data.length === 0;
  return {
    title: [
      { text: name, textStyle: { color: '#909399', fontWeight: 'normal', fontSize: 16 } },
      ...(empty ? [{ text: noDataText, left: 'center', top: 'middle', textStyle: { color: '#909399', fontWeight: 'normal' as const, fontSize: 14 } }] : []),
    ],
    tooltip: { trigger: 'item', valueFormatter: (value: any) => percent(value) },
    legend: { show: !empty, type: 'scroll', orient: 'vertical', right: '10%', top: 16, bottom: 16 },
    series: [{ name, type: 'pie', radius: '58%', center: ['42%', '56%'], showEmptyCircle: false, data }],
  };
};
