package com.ujcms.cms.core.generator;

import com.ujcms.cms.core.domain.Article;
import com.ujcms.cms.core.domain.Task;
import com.ujcms.cms.core.service.ArticleService;
import com.ujcms.cms.core.service.TaskService;
import org.jspecify.annotations.Nullable;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

/**
 * 生成器抽象类
 *
 * @author PONY
 */
public abstract class AbstractGenerator {
    ArticleService articleService;
    TaskService taskService;
    private final ThreadPoolTaskExecutor executor;

    protected AbstractGenerator(ArticleService articleService, TaskService taskService,
                                ThreadPoolTaskExecutor executor) {
        this.articleService = articleService;
        this.taskService = taskService;
        this.executor = executor;
    }

    void execute(Long taskSiteId, Long taskUserId, String taskName, short taskType,
                 boolean deleteOnFinished, LongConsumer consumer) {
        Task task = new Task(taskSiteId, taskUserId, taskName, taskType);
        // 等待状态，在队列里等待线程池运行
        taskService.insert(task);
        Long taskId = task.getId();
        executor.execute(() -> {
            try {
                Task bean = taskService.select(taskId);
                // 任务有可能被删除或停止
                if (bean == null || bean.getStatus() != Task.STATUS_WAITING) {
                    return;
                }
                bean.setStatus(Task.STATUS_RUNNING);
                taskService.update(bean);
                consumer.accept(taskId);

                bean = taskService.select(taskId);
                if (bean == null) {
                    return;
                }
                if (deleteOnFinished && bean.getStatus() == Task.STATUS_RUNNING) {
                    // 结束删除任务
                    taskService.delete(taskId);
                } else {
                    // 正常完成任务
                    bean.setEndDate(OffsetDateTime.now());
                    bean.setStatus(Task.STATUS_DONE);
                    taskService.update(bean);
                }
            } catch (Exception e) {
                // 记录错误信息
                Task bean = taskService.select(taskId);
                if (bean == null) {
                    return;
                }
                bean.setError(e);
                taskService.update(bean);
            }
        });
    }

    void handleArticle(Long taskId, @Nullable Long siteId, Consumer<Article> consumer) {
        handleArticle(taskId, siteId, null, consumer);
    }

    /**
     * @param channelId 栏目ID（含子栏目）。为 {@code null} 则不限栏目
     */
    void handleArticle(Long taskId, @Nullable Long siteId, @Nullable Long channelId, Consumer<Article> consumer) {
        handleArticle(taskId, siteId, channelId, false, consumer);
    }

    /**
     * @param allStatus 不限状态（全文索引）；否则只取已发布、已归档的（静态页）
     */
    void handleArticle(Long taskId, @Nullable Long siteId, @Nullable Long channelId, boolean allStatus,
                       Consumer<Article> consumer) {
        handleArticles(taskId, siteId, channelId, allStatus, list -> list.forEach(consumer));
    }

    /**
     * 按批（每批 100 篇）处理文章。全文索引按批写入，一批只提交一次
     *
     * @param allStatus 不限状态（全文索引）；否则只取已发布、已归档的（静态页）
     */
    void handleArticles(Long taskId, @Nullable Long siteId, @Nullable Long channelId, boolean allStatus,
                        Consumer<List<Article>> consumer) {
        Long minId = 0L;
        int offset = 0;
        int limit = 100;
        int size = limit;
        while (size >= limit) {
            List<Article> list = allStatus
                    ? articleService.selectByMinId(minId, siteId, channelId, null, offset, limit)
                    : articleService.selectByMinId(minId, siteId, channelId, offset, limit);
            size = list.size();
            if (size > 0) {
                consumer.accept(list);
                minId = list.get(size - 1).getId();
            }
            if (updateTask(taskId, size)) {
                break;
            }
        }
    }

    /**
     * 更新任务
     *
     * @param taskId 任务ID
     * @param size   完成数量
     * @return 是否中止任务
     */
    boolean updateTask(Long taskId, int size) {
        Task task = taskService.select(taskId);
        // 任务被删，中止任务
        if (task == null) {
            return true;
        }
        task.setCurrent(task.getCurrent() + size);
        taskService.update(task);
        return task.getStatus() == Task.STATUS_STOP;
    }
}
