package com.ujcms.cms.core.domain;

import com.fasterxml.jackson.annotation.JsonIncludeProperties;
import com.ujcms.cms.core.domain.generated.GeneratedTag;

/**
 * Tag 实体类
 *
 * @author PONY
 */
public class Tag extends GeneratedTag {

    public Tag() {
    }

    public Tag(Long siteId, Long userId, String name) {
        setSiteId(siteId);
        setUserId(userId);
        setName(name);
    }

    public Tag(Long siteId, Long userId, String name, String description) {
        this(siteId, userId, name);
        setDescription(description);
    }

    /**
     * 创建人
     */
    @JsonIncludeProperties({"id", "username", "nickname"})
    private User user = new User();
    /**
     * 站点
     */
    @JsonIncludeProperties({"id", "name"})
    private Site site = new Site();

    public User getUser() {
        return user;
    }

    public void setUser(User user) {
        this.user = user;
    }

    public Site getSite() {
        return site;
    }

    public void setSite(Site site) {
        this.site = site;
    }

    /**
     * 名称的长度上限（与 {@code GeneratedTag.name} 的 {@code @Length} 相同）
     */
    public static final int NAME_MAX = 50;

    public static final String NOT_FOUND = "Tag not found. ID: ";
}