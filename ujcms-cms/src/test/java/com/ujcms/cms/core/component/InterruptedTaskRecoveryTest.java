package com.ujcms.cms.core.component;

import com.ujcms.cms.core.domain.Task;
import com.ujcms.cms.core.service.TaskService;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 上一次进程留下的“等待”“运行中”任务在启动时标成出错（D039）；本次启动过程中新建的不动
 */
class InterruptedTaskRecoveryTest {

    private static Task task(Instant start, short type, short status) {
        Task task = new Task(1L, 1L, "t", type);
        task.setStartDate(OffsetDateTime.ofInstant(start, ZoneOffset.UTC));
        task.setStatus(status);
        return task;
    }

    @Test
    void tasksLeftByThePreviousProcessFailAndNewOnesAreKept() {
        Instant boot = Instant.parse("2026-11-19T00:00:00Z");
        Task html = task(boot.minusSeconds(600), Task.TYPE_HTML, Task.STATUS_RUNNING);
        Task lucene = task(boot.minusSeconds(60), Task.TYPE_LUCENE, Task.STATUS_WAITING);
        Task fresh = task(boot.plusSeconds(5), Task.TYPE_LUCENE, Task.STATUS_WAITING);
        TaskService taskService = mock(TaskService.class);
        when(taskService.selectList(any())).thenReturn(List.of(html, lucene, fresh));
        MessageSource messages = mock(MessageSource.class);
        when(messages.getMessage(eq("error.task.interrupted"), isNull(), any(), eq(Locale.ROOT))).thenReturn("应用重启，任务中断");

        int count = new InterruptedTaskRecovery(taskService, messages).recover(boot);

        assertEquals(2, count);
        assertEquals(Task.STATUS_ERROR, html.getStatus());
        assertEquals("应用重启，任务中断", lucene.getErrorInfo());
        assertEquals(Task.STATUS_WAITING, fresh.getStatus());
        verify(taskService).update(html);
        verify(taskService).update(lucene);
        verify(taskService, never()).update(fresh);
    }
}
