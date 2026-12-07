package com.ujcms.cms.core.component;

import com.ujcms.cms.core.domain.Task;
import com.ujcms.cms.core.service.TaskService;
import com.ujcms.cms.core.service.args.TaskArgs;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;

import java.lang.management.ManagementFactory;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;

/**
 * 应用重启后收尾上一次进程留下的任务（生成静态页、生成索引、导入、翻译、数据迁移）：它们在内存里的线程池中执行，
 * 进程一停就再没有人写结果，“等待”“运行中”会一直挂在 生成管理 › 任务列表 里。启动时标成出错，错误信息“应用重启，任务中断”。
 *
 * <p>只收尾本进程启动之前开始的任务：启动过程中新建的（如首次安装时的“生成全部索引”）不能动。任务上没有记录在哪个节点执行
 * （节点没有稳定的身份），集群里一个节点重启，也会把别的节点上在它启动之前开始、还在执行的任务标成出错：
 * 生成任务结束时照常改回“完成”，导入、翻译、迁移在下一个检查点停下（操作手册“集群部署”）。
 *
 * @author PONY
 */
@Component
public class InterruptedTaskRecovery implements SmartInitializingSingleton {
    private static final Logger logger = LoggerFactory.getLogger(InterruptedTaskRecovery.class);

    private final TaskService taskService;
    private final MessageSource messageSource;

    public InterruptedTaskRecovery(TaskService taskService, MessageSource messageSource) {
        this.taskService = taskService;
        this.messageSource = messageSource;
    }

    @Override
    public void afterSingletonsInstantiated() {
        recover(Instant.ofEpochMilli(ManagementFactory.getRuntimeMXBean().getStartTime()));
    }

    /**
     * @param processStart 本进程启动的时刻：此前开始的任务属于上一次进程
     * @return 标成出错的任务数
     */
    int recover(Instant processStart) {
        List<Task> left = taskService.selectList(TaskArgs.of()
                .status(List.of(Task.STATUS_WAITING, Task.STATUS_RUNNING)));
        // 文案按默认语言（中文）写入，与任务失败时写入的错误信息一致
        String reason = messageSource.getMessage("error.task.interrupted", null, "error.task.interrupted",
                Locale.ROOT);
        int count = 0;
        for (Task task : left) {
            if (!task.getStartDate().toInstant().isBefore(processStart)) {
                continue;
            }
            task.setStatus(Task.STATUS_ERROR);
            task.setEndDate(OffsetDateTime.now());
            task.setErrorInfo(reason);
            taskService.update(task);
            count++;
        }
        if (count > 0) {
            logger.warn("Tasks interrupted by the previous shutdown marked as failed: {}", count);
        }
        return count;
    }
}
