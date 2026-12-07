package com.ujcms.cms.core.listener;

import java.util.Collection;

/**
 * 栏目删除监听器
 *
 * @author PONY
 */
public interface ChannelDeleteListener extends DeleteListenerOrder {
    /**
     * 栏目删除前回调
     *
     * @param channelId 栏目ID
     */
    void preChannelDelete(Long channelId);

    /**
     * 删除前检查：栏目不能删除时抛出异常。删除整棵子树之前对其中每个栏目调用，有一个不能删就整体拒绝，不留下删到一半的树
     *
     * @param channelId 栏目ID
     */
    default void checkChannelDelete(Long channelId) {
    }

    /**
     * 栏目合并前回调：源栏目子树里的栏目随后删除（并逐个触发 {@link #preChannelDelete}），
     * 引用它们、又应当随合并改指目标栏目的数据（如链接）在这里改指，免得被当作删除清理掉
     *
     * @param fromChannelIds 源栏目子树的全部栏目ID
     * @param toChannelId    目标栏目ID
     */
    default void preChannelMerge(Collection<Long> fromChannelIds, Long toChannelId) {
    }
}
