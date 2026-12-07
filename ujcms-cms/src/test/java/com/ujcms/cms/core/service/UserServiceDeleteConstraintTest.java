package com.ujcms.cms.core.service;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.sql.SQLIntegrityConstraintViolationException;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 删除用户被外键挡住时，提示里的约束名从各数据库的错误文字里取出
 */
class UserServiceDeleteConstraintTest {
    @Test
    void mysqlMessageNamesTheConstraint() {
        Exception e = new DataIntegrityViolationException("### Error updating database.", new SQLIntegrityConstraintViolationException(
                "(conn=21) Cannot delete or update a parent row: a foreign key constraint fails (`ujcms`.`ujcms_mailbox`, "
                        + "CONSTRAINT `fk_mailbox_user` FOREIGN KEY (`user_id_`) REFERENCES `ujcms_user` (`id_`))"));
        assertEquals("fk_mailbox_user", UserService.referencingConstraint(e));
    }

    @Test
    void postgresqlMessageNamesTheConstraint() {
        Exception e = new DataIntegrityViolationException("x", new RuntimeException(
                "ERROR: update or delete on table \"ujcms_user\" violates foreign key constraint \"fk_push_user\" "
                        + "on table \"ujcms_push\""));
        assertEquals("fk_push_user", UserService.referencingConstraint(e));
    }

    @Test
    void upperCaseNamesAreLowered() {
        Exception e = new DataIntegrityViolationException("违反引用约束[FK_WECHATMASS_USER]");
        assertEquals("fk_wechatmass_user", UserService.referencingConstraint(e));
    }

    @Test
    void unknownMessageFallsBack() {
        assertEquals("?", UserService.referencingConstraint(new DataIntegrityViolationException("boom")));
    }
}
