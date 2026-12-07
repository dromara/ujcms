package com.ujcms.cms.core.service;

import com.ujcms.cms.core.domain.Group;
import com.ujcms.cms.core.domain.GroupAccess;
import com.ujcms.cms.core.domain.generated.GeneratedGroup;
import com.ujcms.cms.core.listener.GroupDeleteListener;
import com.ujcms.cms.core.mapper.GroupAccessMapper;
import com.ujcms.cms.core.mapper.GroupContributeMapper;
import com.ujcms.cms.core.mapper.GroupMapper;
import com.ujcms.cms.core.service.args.GroupArgs;
import com.ujcms.common.db.identifier.SnowflakeSequence;
import com.ujcms.common.query.QueryInfo;
import com.ujcms.common.query.QueryParser;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 用户组 Service
 *
 * @author PONY
 */
@Service
public class GroupService {
    private final GroupAccessMapper groupAccessMapper;
    private final GroupContributeMapper groupContributeMapper;
    private final GroupMapper mapper;
    private final SnowflakeSequence snowflakeSequence;

    public GroupService(GroupAccessMapper groupAccessMapper, GroupContributeMapper groupContributeMapper,
                        GroupMapper mapper, SnowflakeSequence snowflakeSequence) {
        this.groupAccessMapper = groupAccessMapper;
        this.groupContributeMapper = groupContributeMapper;
        this.mapper = mapper;
        this.snowflakeSequence = snowflakeSequence;
    }


    @Transactional(rollbackFor = Exception.class)
    public void insert(Group bean) {
        bean.setId(snowflakeSequence.nextId());
        mapper.insert(bean);
    }

    @Transactional(rollbackFor = Exception.class)
    public void update(Group bean) {
        mapper.update(bean);
    }

    @Transactional(rollbackFor = Exception.class)
    public void update(Group bean, Collection<Long> accessPermissions, Long siteId) {
        mapper.update(bean);
        groupAccessMapper.deleteByGroupId(bean.getId(), siteId);
        insertAccessPermissions(accessPermissions, bean.getId(), siteId);
    }

    private void insertAccessPermissions(Collection<Long> accessPermissions, Long groupId, Long siteId) {
        accessPermissions.forEach(channelId -> groupAccessMapper.insert(new GroupAccess(groupId, channelId, siteId)));
    }


    @Transactional(rollbackFor = Exception.class)
    public void updateOrder(List<Group> list) {
        int order = 1;
        for (Group bean : list) {
            bean.setOrder(order);
            mapper.update(bean);
            order += 1;
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public int delete(Long id) {
        deleteListeners.forEach(it -> it.preGroupDelete(id));
        // 投稿用户组行随用户组删除（栏目侧配置，无监听器）
        groupContributeMapper.deleteByGroupId(id);
        // 浏览权限行（各站点的栏目浏览权限）同样随用户组删除：外键 fk_groupaccess_group 不级联，留着行会删不掉用户组
        groupAccessMapper.deleteByGroupId(id, null);
        return mapper.delete(id);
    }

    @Transactional(rollbackFor = Exception.class)
    public int delete(List<Long> ids) {
        return ids.stream().filter(Objects::nonNull).mapToInt(this::delete).sum();
    }

    @Nullable
    public Group select(Long id) {
        return mapper.select(id);
    }

    public List<Group> selectList(GroupArgs args) {
        QueryInfo queryInfo = QueryParser.parse(args.getQueryMap(), GeneratedGroup.TABLE_NAME, "order,id");
        return mapper.selectAll(queryInfo);
    }

    public List<Group> listNotAllAccessPermission() {
        GroupArgs args = GroupArgs.of().allAccessPermission(false);
        return selectList(args);
    }

    public List<Long> listAccessPermissions(Long groupId, @Nullable Long siteId) {
        return groupAccessMapper.listChannelByGroupId(groupId, siteId);
    }

    public Group getAnonymous() {
        Group group = select(Group.ANONYMOUS_ID);
        if (group == null) {
            throw new IllegalStateException("Anonymous Group data not exist!");
        }
        return group;
    }

    private List<GroupDeleteListener> deleteListeners = Collections.emptyList();

    @Lazy
    @Autowired(required = false)
    public void setDeleteListeners(List<GroupDeleteListener> deleteListeners) {
        this.deleteListeners = deleteListeners;
    }
}