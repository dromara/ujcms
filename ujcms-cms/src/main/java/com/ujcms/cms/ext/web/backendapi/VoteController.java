package com.ujcms.cms.ext.web.backendapi;

import com.fasterxml.jackson.annotation.JsonView;
import com.ujcms.cms.core.aop.annotations.OperationLog;
import com.ujcms.cms.core.aop.enums.OperationType;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.web.support.ValidUtils;
import com.ujcms.cms.ext.domain.Vote;
import com.ujcms.cms.ext.service.VoteService;
import com.ujcms.cms.ext.service.args.VoteArgs;
import com.ujcms.common.db.order.MoveOrderParams;
import com.ujcms.common.web.Entities;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.Responses.Body;
import com.ujcms.common.web.Views;
import com.ujcms.common.web.exception.Http404Exception;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Optional;

import static com.ujcms.cms.core.support.Constants.validPage;
import static com.ujcms.cms.core.support.Constants.validPageSize;
import static com.ujcms.cms.core.support.UrlConstants.BACKEND_API;
import static com.ujcms.cms.ext.domain.Vote.NOT_FOUND;
import static com.ujcms.common.db.MyBatis.springPage;
import static com.ujcms.common.query.QueryUtils.getQueryMap;

/**
 * 投票 Controller
 *
 * @author PONY
 */
@RestController("backendVoteController")
@RequestMapping(BACKEND_API + "/ext/vote")
public class VoteController {
    private final VoteService service;

    public VoteController(VoteService service) {
        this.service = service;
    }

    @GetMapping
    @JsonView(Views.List.class)
    @PreAuthorize("hasAnyAuthority('vote:list','*')")
    public Page<Vote> list(@RequestParam("page") Integer page, @RequestParam("pageSize") Integer pageSize,
                           HttpServletRequest request) {
        VoteArgs args = VoteArgs.of(getQueryMap(request.getQueryString()));
        args.siteId(Contexts.getCurrentSiteId());
        return springPage(service.selectPage(args, validPage(page), validPageSize(pageSize)));
    }

    @GetMapping("{id}")
    @PreAuthorize("hasAnyAuthority('vote:show','*')")
    public Vote show(@PathVariable("id") Long id) {
        Vote bean = service.select(id);
        if (bean == null) {
            throw new Http404Exception("Vote not found. ID = " + id);
        }
        ValidUtils.dataInSite(bean.getSiteId(), Contexts.getCurrentSiteId());
        return bean;
    }

    @PostMapping
    @PreAuthorize("hasAnyAuthority('vote:create','*')")
    @OperationLog(module = "vote", operation = "create", type = OperationType.CREATE)
    public ResponseEntity<Body> create(@RequestBody @Valid Vote bean) {
        Vote vote = new Vote();
        Entities.copy(bean, vote, "siteId", "total");
        vote.setSiteId(Contexts.getCurrentSiteId());
        service.insert(vote, bean.getOptions());
        return Responses.ok();
    }

    @PutMapping
    @PreAuthorize("hasAnyAuthority('vote:update','*')")
    @OperationLog(module = "vote", operation = "update", type = OperationType.UPDATE)
    public ResponseEntity<Body> update(@RequestBody @Valid Vote bean) {
        Vote vote = service.select(bean.getId());
        if (vote == null) {
            throw new Http404Exception("Vote not found. ID = " + bean.getId());
        }
        // 按库中的投票校验站点：请求体里的站点ID由调用方填写，不能作数
        ValidUtils.dataInSite(vote.getSiteId(), Contexts.getCurrentSiteId());
        // 来源三元组由种子导入器专管：编辑不得改写或清除；参与人次只由投票累加，编辑框里带回的是打开时的旧值
        Entities.copy(bean, vote, "siteId", "total", "times", "origin", "originId", "originHash");
        service.update(vote, bean.getOptions());
        return Responses.ok();
    }

    @PostMapping("update-order")
    @PreAuthorize("hasAnyAuthority('vote:update','*')")
    @OperationLog(module = "vote", operation = "updateOrder", type = OperationType.UPDATE)
    public ResponseEntity<Body> updateOrder(@RequestBody @Valid MoveOrderParams params) {
        Site site = Contexts.getCurrentSite();
        Vote fromBean = Optional.ofNullable(service.select(params.getFromId()))
                .orElseThrow(() -> new Http404Exception(NOT_FOUND + params.getFromId()));
        Vote toBean = Optional.ofNullable(service.select(params.getToId()))
                .orElseThrow(() -> new Http404Exception(NOT_FOUND + params.getToId()));
        ValidUtils.dataInSite(fromBean.getSiteId(), site.getId());
        ValidUtils.dataInSite(toBean.getSiteId(), site.getId());
        service.moveOrder(fromBean.getId(), toBean.getId());
        return Responses.ok();
    }

    @DeleteMapping
    @PreAuthorize("hasAnyAuthority('vote:delete','*')")
    @OperationLog(module = "vote", operation = "delete", type = OperationType.DELETE)
    public ResponseEntity<Body> delete(@RequestBody List<Long> ids) {
        Long siteId = Contexts.getCurrentSiteId();
        for (Long id : ids) {
            Vote bean = service.select(id);
            if (bean == null) {
                continue;
            }
            ValidUtils.dataInSite(bean.getSiteId(), siteId);
            service.delete(bean.getId());
        }
        service.delete(ids);
        return Responses.ok();
    }
}