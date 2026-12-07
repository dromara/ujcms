package com.ujcms.cms.core.service;

import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.mapper.OrgArticleMapper;
import com.ujcms.cms.core.mapper.OrgChannelMapper;
import com.ujcms.cms.core.mapper.OrgMapper;
import com.ujcms.cms.core.mapper.OrgPermMapper;
import com.ujcms.cms.core.mapper.OrgTreeMapper;
import com.ujcms.cms.core.mapper.RoleOrgMapper;
import com.ujcms.cms.core.mapper.UserOrgMapper;
import com.ujcms.common.db.identifier.SnowflakeSequence;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 组织关系判定直接读 {@code count(*)} 的结果。以前经 PageHelper 的 {@code doCount} 计数：含聚合函数的查询被包成
 * {@code select count(0) from (select count(*) ...)}，数的是那一行汇总，恒为 1——进入站点、管理用户的组织范围从不拒绝
 */
class OrgServiceRelationTest {
    private OrgTreeMapper treeMapper;
    private OrgService service;

    @BeforeEach
    void setUp() {
        treeMapper = mock(OrgTreeMapper.class);
        service = new OrgService(mock(OrgMapper.class), treeMapper, mock(OrgArticleMapper.class),
                mock(OrgChannelMapper.class), mock(OrgPermMapper.class), mock(UserOrgMapper.class),
                mock(RoleOrgMapper.class), mock(SnowflakeSequence.class));
    }

    @Test
    void canEnterSiteFollowsTheRelationCount() {
        User user = new User();
        user.setId(5L);
        user.setOrgId(20L);
        when(treeMapper.countByUser(5L, 20L, 30L)).thenReturn(0);
        when(treeMapper.countByUser(5L, 20L, 40L)).thenReturn(1);

        assertFalse(service.canEnterSite(user, 30L));
        assertTrue(service.canEnterSite(user, 40L));
    }

    @Test
    void isDescendantLooksDownwardOnly() {
        when(treeMapper.countByAncestorId(1L, 2L)).thenReturn(1);
        when(treeMapper.countByAncestorId(2L, 1L)).thenReturn(0);

        assertTrue(service.isDescendant(1L, 2L));
        assertFalse(service.isDescendant(2L, 1L));
    }
}
