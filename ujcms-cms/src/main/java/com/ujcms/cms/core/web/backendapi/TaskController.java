package com.ujcms.cms.core.web.backendapi;

import com.ujcms.cms.core.aop.annotations.OperationLog;
import com.ujcms.cms.core.aop.enums.OperationType;
import com.ujcms.cms.core.domain.Task;
import com.ujcms.cms.core.service.TaskService;
import com.ujcms.cms.core.service.args.TaskArgs;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.web.support.ValidUtils;
import com.ujcms.common.web.Entities;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.Responses.Body;
import com.ujcms.common.web.exception.Http404Exception;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Set;

import static com.ujcms.cms.core.support.Constants.validPage;
import static com.ujcms.cms.core.support.Constants.validPageSize;
import static com.ujcms.cms.core.support.UrlConstants.BACKEND_API;
import static com.ujcms.common.db.MyBatis.springPage;
import static com.ujcms.common.query.QueryUtils.getQueryMap;

/**
 * 任务 Controller
 *
 * @author PONY
 */
@RestController("backendTaskController")
@RequestMapping(BACKEND_API + "/core/task")
public class TaskController {
    private final TaskService service;

    public TaskController(TaskService service) {
        this.service = service;
    }

    /**
     * 列表的查询条件、排序可以关联的字段（docs/spec/article-data-permission/plan.md D24）：任务列表按发起人的用户名排序
     */
    private static final Set<String> QUERY_JOINS = Set.of("user-username");

    @GetMapping
    @PreAuthorize("hasAnyAuthority('task:list','*')")
    public Page<Task> list(Integer page, Integer pageSize, HttpServletRequest request) {
        TaskArgs args = TaskArgs.of(getQueryMap(request.getQueryString(), QUERY_JOINS)).siteId(Contexts.getCurrentSiteId());
        return springPage(service.selectPage(args, validPage(page), validPageSize(pageSize)));
    }

    @GetMapping("{id}")
    @PreAuthorize("hasAnyAuthority('task:show','*')")
    public Task show(@PathVariable Long id) {
        Task bean = service.select(id);
        if (bean == null) {
            throw new Http404Exception(Task.NOT_FOUND + id);
        }
        ValidUtils.dataInSite(bean.getSiteId(), Contexts.getCurrentSiteId());
        return bean;
    }

    @PostMapping
    @PreAuthorize("hasAnyAuthority('task:create','*')")
    @OperationLog(module = "task", operation = "create", type = OperationType.CREATE)
    public ResponseEntity<Body> create(@RequestBody Task bean) {
        Task task = new Task();
        Entities.copy(bean, task, "siteId");
        task.setSiteId(Contexts.getCurrentSiteId());
        service.insert(task);
        return Responses.ok();
    }

    @PutMapping
    @PreAuthorize("hasAnyAuthority('task:update','*')")
    @OperationLog(module = "task", operation = "update", type = OperationType.UPDATE)
    public ResponseEntity<Body> update(@RequestBody Task bean) {
        Task task = service.select(bean.getId());
        if (task == null) {
            return Responses.notFound("Task not found. ID = " + bean.getId());
        }
        // 先按任务原来所在的站点判断，再抄请求里的值（站点不从请求里取）：先抄后查，查的就是调用方自己填的 siteId
        ValidUtils.dataInSite(task.getSiteId(), Contexts.getCurrentSiteId());
        Entities.copy(bean, task, "siteId");
        service.update(task);
        return Responses.ok();
    }

    @DeleteMapping
    @PreAuthorize("hasAnyAuthority('task:delete','*')")
    @OperationLog(module = "task", operation = "delete", type = OperationType.DELETE)
    public ResponseEntity<Body> delete(@RequestBody List<Long> ids) {
        for (Long id : ids) {
            Task task = service.select(id);
            if (task == null) {
                return Responses.notFound(Task.NOT_FOUND + id);
            }
            ValidUtils.dataInSite(task.getSiteId(), Contexts.getCurrentSiteId());
            service.delete(id);
        }
        return Responses.ok();
    }
}