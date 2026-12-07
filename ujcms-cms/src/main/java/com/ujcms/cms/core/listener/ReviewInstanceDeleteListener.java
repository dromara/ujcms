package com.ujcms.cms.core.listener;

/**
 * 审核流程实例被管理员删除后的回调。审核对象（表单等）不能停在“待审核”“审核中”却再没有任务：审核列表里看不到，
 * 提交也不起作用。流程实例的管理在基础版，审核对象可能属于更高的版本，由各自的版本实现本接口，基础版不依赖它们。
 *
 * @author PONY
 */
public interface ReviewInstanceDeleteListener {
    /**
     * 流程实例已删除
     *
     * @param category          流程类别，如表单的 {@code Form.PROCESS_CATEGORY}
     * @param businessKey       审核对象的ID
     * @param processInstanceId 被删除的流程实例ID
     * @param reason            退回原因，已按操作员的语言取好
     */
    void reviewInstanceDeleted(String category, String businessKey, String processInstanceId, String reason);
}
