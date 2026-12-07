package com.ujcms.cms.core.service;

import com.ujcms.cms.core.mapper.ShortMessageMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * 会员注销时，验证码发送记录中的原手机号、邮箱改为脱敏后的值（GB/T 35273 8.5 f），记录本身保留
 */
class ShortMessageServiceMaskReceiversTest {
    private final ShortMessageMapper mapper = mock(ShortMessageMapper.class);
    private final ShortMessageService service = new ShortMessageService(mapper, null, null, null);

    @Test
    void masksEachReceiverAndSkipsBlanks() {
        when(mapper.maskReceiver(anyString(), anyString())).thenReturn(2, 1);

        int count = service.maskReceivers("13800138000", null, " ", "alice@example.com");

        assertEquals(3, count);
        verify(mapper).maskReceiver("13800138000", "138****8000");
        verify(mapper).maskReceiver("alice@example.com", "ali**********.com");
        verifyNoMoreInteractions(mapper);
    }
}
