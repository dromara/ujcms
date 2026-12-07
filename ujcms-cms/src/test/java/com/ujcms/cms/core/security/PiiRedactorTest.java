package com.ujcms.cms.core.security;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class PiiRedactorTest {
    @Test
    void replacesMobileEmailAndIdNumber() {
        assertEquals("联系我 [手机号] 或 [邮箱]，证件 [证件号]。",
                PiiRedactor.redact("联系我 13800138000 或 zhang.san@example.com.cn，证件 36010219900307123X。"));
    }

    @Test
    void mobileWithCountryCode() {
        assertEquals("电话[手机号]", PiiRedactor.redact("电话+86 13912345678"));
    }

    @Test
    void leavesOtherNumbersAlone() {
        // 订单号、超过 11 位的数字串、座机号不是手机号
        assertEquals("订单 2026120312345678，座机 0791-88888888，编号 138001380001",
                PiiRedactor.redact("订单 2026120312345678，座机 0791-88888888，编号 138001380001"));
    }

    @Test
    void nullAndEmpty() {
        assertNull(PiiRedactor.redact(null));
        assertEquals("", PiiRedactor.redact(""));
    }
}
