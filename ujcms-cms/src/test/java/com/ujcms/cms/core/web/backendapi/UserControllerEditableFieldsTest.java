package com.ujcms.cms.core.web.backendapi;

import com.ujcms.cms.core.component.UserBatchService;
import com.ujcms.cms.core.domain.Org;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.domain.UserExt;
import com.ujcms.cms.core.security.SeparationOfDuties;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.service.OrgService;
import com.ujcms.cms.core.service.RoleService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.Props;
import com.ujcms.cms.core.web.support.RecentLoginRequiredException;
import com.ujcms.cms.core.web.support.RecentLogins;
import com.ujcms.common.web.exception.Http400Exception;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.beans.PropertyDescriptor;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 后台新增、修改用户只从请求里取登记过的字段（{@code UserController.EDITABLE_FIELDS}）。
 * 以前是“除了这几个都抄”的排除清单，漏了两个：历史密码（请求里永远是空值，后台每保存一次用户就清空他的历史密码）
 * 和密码修改时间（可以由请求指定，口令有效期随之失效）。
 */
class UserControllerEditableFieldsTest {
    private static final long SITE_ORG = 10L;
    /**
     * 可写的简单类型属性里不从请求里取的：各有专门的接口或由程序维护。新添一个属性时，要么加到这里，
     * 要么加到 {@code EDITABLE_FIELDS}——下面的测试要求每个属性都归了类
     */
    private static final Set<String> NOT_EDITABLE = Set.of(
            // 标识、由程序维护的时间和计数
            "id", "created", "loginDate", "loginIp", "loginCount", "errorDate", "errorCount",
            // 口令及其状态：修改密码、重置密码
            "password", "passwordModified", "historyPassword", "pwdMustChange", "tokenVersion",
            // 状态、等级、类型：修改状态、权限设置；类型在新增、修改里只做“管理员 / 会员”的切换，单独处理
            "status", "rank", "type",
            // 由手机号码、邮箱和自定义字段算出来的存储值
            "mobileIndex", "emailIndex", "mainsJson", "clobsJson");

    private final OrgService orgService = mock(OrgService.class);
    private final UserService userService = mock(UserService.class);
    private final UserController controller = new UserController(mock(RoleService.class), orgService, userService,
            mock(UserBatchService.class), mock(Props.class), mock(SeparationOfDuties.class), mock(ConfigService.class),
            mock(com.ujcms.cms.core.service.UserTotpService.class));

    @BeforeEach
    void setUp() {
        Org org = new Org();
        org.setId(SITE_ORG);
        User operator = new User();
        operator.setId(5L);
        operator.setOrgId(SITE_ORG);
        operator.setOrg(org);
        operator.setRank((short) 1);
        Contexts.setCurrentUser(operator);
        Site site = new Site();
        site.setId(1L);
        site.setOrgId(SITE_ORG);
        Contexts.setCurrentSite(site);
        when(orgService.isDescendant(SITE_ORG, SITE_ORG)).thenReturn(true);
    }

    @AfterEach
    void tearDown() {
        Contexts.clearCurrentUser();
        Contexts.clearCurrentSite();
    }

    private User stored(short type) {
        User user = new User();
        user.setId(7L);
        user.setOrgId(SITE_ORG);
        user.setRank((short) 5);
        user.setUsername("alice");
        user.setType(type);
        when(userService.select(7L)).thenReturn(user);
        return user;
    }

    private static UserController.UserParams request() {
        UserController.UserParams params = new UserController.UserParams();
        params.setId(7L);
        params.setOrgId(SITE_ORG);
        params.setUsername("alice");
        return params;
    }

    @Test
    void everyWritablePropertyIsEitherEditableOrDeliberatelyNot() {
        Set<String> writable = new TreeSet<>();
        for (PropertyDescriptor pd : BeanUtils.getPropertyDescriptors(User.class)) {
            // 与 Entities.copy 相同的条件：有读有写、简单值类型
            if (pd.getReadMethod() != null && pd.getWriteMethod() != null
                    && BeanUtils.isSimpleValueType(pd.getReadMethod().getReturnType())) {
                writable.add(pd.getName());
            }
        }
        Set<String> classified = new TreeSet<>(NOT_EDITABLE);
        classified.addAll(Arrays.asList(UserController.EDITABLE_FIELDS));

        assertEquals(writable, classified,
                "User 的每个可写属性都要归类：从请求里取的放进 UserController.EDITABLE_FIELDS，不取的放进 NOT_EDITABLE");
    }

    @Test
    void anEditKeepsThePasswordHistoryAndThePasswordAge() {
        User user = stored(User.TYPE_NORMAL);
        OffsetDateTime changed = OffsetDateTime.now().minusDays(80);
        user.setHistoryPassword("{pbkdf2}old1,{pbkdf2}old2");
        user.setPasswordModified(changed);
        UserController.UserParams params = request();
        params.setRealName("爱丽丝");
        // 请求指定一个将来的密码修改时间，想把口令有效期往后推
        params.setPasswordModified(OffsetDateTime.now().plusYears(10));

        controller.update(params, 0);

        assertEquals("爱丽丝", user.getRealName());
        assertEquals("{pbkdf2}old1,{pbkdf2}old2", user.getHistoryPassword());
        assertEquals(changed, user.getPasswordModified());
        verify(userService).update(user, user.getExt());
    }

    @Test
    void theAccountTypeSwitchesBetweenAdministratorAndMemberOnly() {
        User user = stored(User.TYPE_NORMAL);
        UserController.UserParams toMember = request();
        toMember.setType(User.TYPE_MEMBER);

        controller.update(toMember, 0);
        assertEquals(User.TYPE_MEMBER, user.getType());

        // 审计管理员等类型在“权限设置”里改，那里另有权限并要再次验证口令
        UserController.UserParams toAudit = request();
        toAudit.setType(User.TYPE_AUDIT);
        assertThrows(Http400Exception.class, () -> controller.update(toAudit, 0));
        assertEquals(User.TYPE_MEMBER, user.getType());
    }

    @Test
    void aSeparationOfDutiesTypeIsNotDroppedHere() {
        User user = stored(User.TYPE_SYSTEM);
        UserController.UserParams toNormal = request();
        toNormal.setType(User.TYPE_NORMAL);

        assertThrows(Http400Exception.class, () -> controller.update(toNormal, 0));
        assertEquals(User.TYPE_SYSTEM, user.getType());
        verify(userService, never()).update(any(User.class), any(UserExt.class));

        // 控制台把整个对象回传：类型没变，照常保存；没带类型也保留原值
        UserController.UserParams same = request();
        same.setType(User.TYPE_SYSTEM);
        controller.update(same, 0);
        controller.update(request(), 0);
        assertEquals(User.TYPE_SYSTEM, user.getType());
    }

    @Test
    void aNewAccountIsAnAdministratorOrAMember() {
        UserController.UserParams audit = new UserController.UserParams();
        audit.setUsername("bob");
        audit.setOrgId(SITE_ORG);
        audit.setType(User.TYPE_AUDIT);

        assertThrows(Http400Exception.class, () -> controller.create(audit, 0));
        verify(userService, never()).insert(any(), any(), any());
    }

    /**
     * 改的是邮箱或手机号码时，要在再次验证口令的窗口之内：那是这个账号凭验证码找回口令的通道，
     * 换掉它再走一遍“找回密码”，借来的一个会话就变成了长期的控制
     */
    @Test
    void changingTheResetChannelNeedsARecentPasswordCheck() {
        MockHttpServletRequest httpRequest = new MockHttpServletRequest();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(httpRequest));
        try {
            stored(User.TYPE_NORMAL).setEmail("old@example.com");
            UserController.UserParams params = request();
            params.setEmail("new@example.com");

            RecentLogins.bind(httpRequest, () -> false);
            assertThrows(RecentLoginRequiredException.class, () -> controller.update(params, 0));
            verify(userService, never()).update(any(User.class), any(UserExt.class));

            // 验证过口令之后重试（用户是重新读出来的）
            User user = stored(User.TYPE_NORMAL);
            user.setEmail("old@example.com");
            RecentLogins.bind(httpRequest, () -> true);
            controller.update(params, 0);
            assertEquals("new@example.com", user.getEmail());
            verify(userService).update(user, user.getExt());
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
    }

    /**
     * 改用户名：这个账号的登录一律结束，“记住我”的令牌按原用户名删除。前台会话和“记住我”是按用户名找人的，
     * 原用户名随后可以被别人注册
     */
    @Test
    void renamingAnAccountEndsItsLoginsUnderTheOldName() {
        User user = stored(User.TYPE_NORMAL);
        UserController.UserParams params = request();
        params.setUsername("alice2");

        controller.update(params, 0);

        assertEquals("alice2", user.getUsername());
        verify(userService).endAllLogins(user, "alice");
        verify(userService).update(user, user.getExt());
    }

    @Test
    void anEditThatKeepsTheUsernameEndsNoLogin() {
        User user = stored(User.TYPE_NORMAL);
        UserController.UserParams params = request();
        params.setNickname("小爱");

        controller.update(params, 0);

        verify(userService, never()).endAllLogins(any(User.class), any());
        verify(userService, never()).endAllLogins(any(User.class));
        verify(userService).update(user, user.getExt());
    }

    @Test
    void aStatusChangeGoesThroughTheServiceThatEndsLogins() {
        User user = stored(User.TYPE_NORMAL);
        UserController.UpdateStatusParams params = new UserController.UpdateStatusParams();
        params.ids = java.util.List.of(7L);
        params.status = User.STATUS_LOCKED;

        controller.updateStatus(params);

        verify(userService).updateStatus(user, User.STATUS_LOCKED);
    }

    @Test
    void anEditThatLeavesTheResetChannelAloneNeedsNoPasswordCheck() {
        // 没有请求上下文、没有登记过判断：只要没动邮箱和手机号码就不问
        User user = stored(User.TYPE_NORMAL);
        user.setEmail("old@example.com");
        user.setMobile("13800138000");
        UserController.UserParams params = request();
        params.setEmail("old@example.com");
        params.setMobile("13800138000");
        params.setNickname("小爱");

        controller.update(params, 0);

        assertEquals("小爱", user.getNickname());
        verify(userService).update(user, user.getExt());
    }

    /**
     * 单个新增、修改与批量录入、导入同一套规则：邮箱、手机号码的写法不对时 400；
     * 请求体不整体校验，居住地、自我介绍等超过实体的长度上限时同样 400，不让它进数据库
     */
    @Test
    void aNewAccountIsCheckedLikeBatchEntry() {
        UserController.UserParams badEmail = new UserController.UserParams();
        badEmail.setUsername("bob");
        badEmail.setOrgId(SITE_ORG);
        badEmail.setEmail("bob.example.com");
        assertThrows(Http400Exception.class, () -> controller.create(badEmail, 0));

        UserController.UserParams badMobile = new UserController.UserParams();
        badMobile.setUsername("bob");
        badMobile.setOrgId(SITE_ORG);
        badMobile.setMobile("call me");
        assertThrows(Http400Exception.class, () -> controller.create(badMobile, 0));

        UserController.UserParams longBio = new UserController.UserParams();
        longBio.setUsername("bob");
        longBio.setOrgId(SITE_ORG);
        longBio.setBio("字".repeat(1001));
        assertThrows(Http400Exception.class, () -> controller.create(longBio, 0));
        verify(userService, never()).insert(any(), any(), any());

        UserController.UserParams fine = new UserController.UserParams();
        fine.setUsername("bob");
        fine.setOrgId(SITE_ORG);
        fine.setEmail("bob@example.com");
        fine.setMobile("+86 138-0013-8000");
        fine.setLocation("地".repeat(200));
        fine.setBio("字".repeat(1000));
        controller.create(fine, 0);
        verify(userService).insert(any(), any(), any());
    }

    @Test
    void anOldValueOverTheLimitDoesNotBlockOtherEdits() {
        // 以前的控制台允许居住地写 255 字、自我介绍写 2000 字，MySQL 按字符存下了：不改它们时照常保存别的属性
        User user = stored(User.TYPE_NORMAL);
        user.setLocation("地".repeat(255));
        user.setBio("字".repeat(2000));
        user.setEmail("legacy@localhost");
        UserController.UserParams params = request();
        params.setLocation("地".repeat(255));
        params.setBio("字".repeat(2000));
        params.setEmail("legacy@localhost");
        params.setNickname("小爱");

        controller.update(params, 0);
        assertEquals("小爱", user.getNickname());

        UserController.UserParams longer = request();
        longer.setLocation("地".repeat(256));
        longer.setBio("字".repeat(2000));
        longer.setEmail("legacy@localhost");
        assertThrows(Http400Exception.class, () -> controller.update(longer, 0));
    }
}
