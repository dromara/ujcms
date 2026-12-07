package com.ujcms.cms.core.web.backendapi;

import static com.ujcms.cms.core.support.Constants.*;
import static com.ujcms.cms.core.support.Constants.validLimit;
import static com.ujcms.cms.core.support.UrlConstants.BACKEND_API;
import static com.ujcms.common.db.MyBatis.springPage;
import static com.ujcms.common.query.QueryUtils.getQueryMap;

import com.ujcms.cms.core.aop.annotations.OperationLog;
import com.ujcms.cms.core.aop.enums.OperationType;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.Tag;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.service.TagService;
import com.ujcms.cms.core.service.args.TagArgs;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.web.support.ValidUtils;
import com.ujcms.common.web.Entities;
import com.ujcms.common.web.Responses.Body;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.exception.Http400Exception;
import com.ujcms.common.web.exception.Http404Exception;

import java.util.List;
import java.util.Set;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * Tag Controller
 *
 * @author PONY
 */
@RestController("backendTagController")
@RequestMapping(BACKEND_API + "/core/tag")
public class TagController {
    private final TagService service;

    public TagController(TagService service) {
        this.service = service;
    }

    /**
     * 列表可以按创建人的用户名排序（创建人一列）
     */
    private static final Set<String> QUERY_JOINS = Set.of("user-username");

    @GetMapping
    @PreAuthorize("hasAnyAuthority('tag:list','*')")
    public Page<Tag> page(@RequestParam("page") Integer page, @RequestParam("pageSize") Integer pageSize,
                          HttpServletRequest request) {
        TagArgs args = TagArgs.of(getQueryMap(request.getQueryString(), QUERY_JOINS)).siteId(Contexts.getCurrentSiteId());
        return springPage(service.selectPage(args, validPage(page), validPageSize(pageSize)));
    }

    @GetMapping("list")
    @PreAuthorize("hasAnyAuthority('tag:list','*')")
    public List<Tag> list(@Nullable Integer offset, @Nullable Integer limit, HttpServletRequest request) {
        TagArgs args = TagArgs.of(getQueryMap(request.getQueryString(), QUERY_JOINS)).siteId(Contexts.getCurrentSiteId());
        return service.selectList(args, validOffset(offset), validLimit(limit));
    }

    @GetMapping("{id}")
    @PreAuthorize("hasAnyAuthority('tag:show','*')")
    public Tag show(@PathVariable("id") Long id) {
        Tag bean = service.select(id);
        if (bean == null) {
            throw new Http404Exception(Tag.NOT_FOUND + id);
        }
        ValidUtils.dataInSite(bean.getSiteId(), Contexts.getCurrentSiteId());
        return bean;
    }

    @PostMapping
    @PreAuthorize("hasAnyAuthority('tag:create','*')")
    @OperationLog(module = "tag", operation = "create", type = OperationType.CREATE)
    public ResponseEntity<Body> create(@RequestBody @Valid Tag bean) {
        Site site = Contexts.getCurrentSite();
        User user = Contexts.getCurrentUser();
        Tag tag = new Tag();
        Entities.copy(bean, tag, "siteId", "userId", "created", "refers");
        tag.setSiteId(site.getId());
        tag.setUserId(user.getId());
        // 同名的标签不能有两个：文章按名称找标签，重名的话带这个标签的文章都保存不了
        if (service.nameExists(site.getId(), tag.getName(), null)) {
            throw new Http400Exception("error.tag.nameExists", tag.getName());
        }
        service.insert(tag);
        return Responses.ok();
    }

    @PutMapping
    @PreAuthorize("hasAnyAuthority('tag:update','*')")
    @OperationLog(module = "tag", operation = "update", type = OperationType.UPDATE)
    public ResponseEntity<Body> update(@RequestBody @Valid Tag bean) {
        Site site = Contexts.getCurrentSite();
        Tag tag = service.select(bean.getId());
        if (tag == null) {
            throw new Http404Exception(Tag.NOT_FOUND + bean.getId());
        }
        ValidUtils.dataInSite(tag.getSiteId(), site.getId());
        Entities.copy(bean, tag, "siteId", "userId", "created", "refers");
        if (service.nameExists(site.getId(), tag.getName(), tag.getId())) {
            throw new Http400Exception("error.tag.nameExists", tag.getName());
        }
        service.update(tag);
        return Responses.ok();
    }

    @DeleteMapping
    @PreAuthorize("hasAnyAuthority('tag:delete','*')")
    @OperationLog(module = "tag", operation = "delete", type = OperationType.DELETE)
    public ResponseEntity<Body> delete(@RequestBody List<Long> ids) {
        Site site = Contexts.getCurrentSite();
        for (Long id : ids) {
            Tag bean = service.select(id);
            if (bean == null) {
                throw new Http404Exception(Tag.NOT_FOUND + id);
            }
            ValidUtils.dataInSite(bean.getSiteId(), site.getId());
            service.delete(id);
        }
        return Responses.ok();
    }
}