package com.ujcms.cms.core.service;

import com.github.pagehelper.Page;
import com.github.pagehelper.page.PageMethod;
import com.ujcms.cms.core.domain.Tag;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.listener.SiteDeleteListener;
import com.ujcms.cms.core.listener.UserDeleteListener;
import com.ujcms.cms.core.mapper.ArticleTagMapper;
import com.ujcms.cms.core.mapper.TagMapper;
import com.ujcms.cms.core.service.args.TagArgs;
import com.ujcms.common.db.identifier.SnowflakeSequence;
import com.ujcms.common.query.QueryInfo;
import com.ujcms.common.query.QueryParser;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

/**
 * Tag Service
 *
 * @author PONY
 */
@Service
public class TagService implements SiteDeleteListener, UserDeleteListener {
    private final ArticleTagMapper articleTagMapper;
    private final TagMapper mapper;
    private final SnowflakeSequence snowflakeSequence;

    public TagService(ArticleTagMapper articleTagMapper, TagMapper mapper, SnowflakeSequence snowflakeSequence) {
        this.articleTagMapper = articleTagMapper;
        this.mapper = mapper;
        this.snowflakeSequence = snowflakeSequence;
    }

    @Transactional(rollbackFor = Exception.class)
    public void insert(Tag bean) {
        bean.setId(snowflakeSequence.nextId());
        mapper.insert(bean);
    }

    @Transactional(rollbackFor = Exception.class)
    public void update(Tag bean) {
        mapper.update(bean);
    }

    @Transactional(rollbackFor = Exception.class)
    public int delete(Long id) {
        articleTagMapper.deleteByTagId(id);
        return mapper.delete(id);
    }

    @Transactional(rollbackFor = Exception.class)
    public int delete(List<Long> ids) {
        return ids.stream().filter(Objects::nonNull).mapToInt(this::delete).sum();
    }

    @Nullable
    public Tag select(Long id) {
        return mapper.select(id);
    }

    public List<Tag> selectList(TagArgs args) {
        QueryInfo queryInfo = QueryParser.parse(args.getQueryMap(), Tag.TABLE_NAME, "id_desc");
        return mapper.selectAll(queryInfo);
    }

    /**
     * 文章的TAG列表（按关联顺序）。实体上的 tags 集合为懒加载，跨会话读取不可靠时用本方法直查
     *
     * @param articleId 文章ID
     * @return TAG列表
     */
    public List<Tag> listByArticleId(Long articleId) {
        return mapper.listByArticleId(articleId);
    }

    public List<Tag> selectList(TagArgs args, int offset, int limit) {
        return PageMethod.offsetPage(offset, limit, false).doSelectPage(() -> selectList(args));
    }

    public Page<Tag> selectPage(TagArgs args, int page, int pageSize) {
        return PageMethod.startPage(page, pageSize).doSelectPage(() -> selectList(args));
    }

    @Nullable
    public Tag selectByName(Long siteId, String name) {
        List<Tag> list = mapper.selectByName(siteId, name);
        return list.isEmpty() ? null : list.get(0);
    }

    /**
     * 本站是否已有同名标签（按数据库的比较规则，MySQL 默认不分大小写）
     *
     * @param excludeId 排除的标签ID（修改时为自身）
     */
    public boolean nameExists(Long siteId, String name, @Nullable Long excludeId) {
        return mapper.selectByName(siteId, name).stream().anyMatch(tag -> !tag.getId().equals(excludeId));
    }

    public int reduceReferByArticleId(Long articleId) {
        return mapper.reduceReferByArticleId(articleId);
    }

    @Override
    public void preSiteDelete(Long siteId) {
        mapper.deleteBySiteId(siteId);
    }

    @Override
    public void preUserDelete(Long userId) {
        // 将该用户创建的标签改派为匿名，避免 fk_tag_user 阻断用户删除（会员博文可创建标签）。
        // 与 ArticleService.preUserDelete 改派 modifiedUserId 一致：标签是站点共享词汇，改派而非删除
        mapper.updateUser(userId, User.ANONYMOUS_ID);
    }

    @Override
    public int deleteListenerOrder() {
        return 100;
    }

}