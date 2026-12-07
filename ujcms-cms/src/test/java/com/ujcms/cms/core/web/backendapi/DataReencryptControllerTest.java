package com.ujcms.cms.core.web.backendapi;

import com.ujcms.cms.core.security.SecretDecryptException;
import com.ujcms.cms.core.security.SecretReencryptor;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.web.backendapi.DataReencryptController.ReencryptDataResult;
import com.ujcms.cms.ext.service.MessageBoardService;
import com.ujcms.common.web.Responses.Body;
import org.apache.ibatis.exceptions.PersistenceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 更换 {@code ujcms.data-secret-key} 之后的重新加密：全局设置、用户、留言、二次开发登记的其它数据依次处理，各批以上一批的最大 ID 为游标；
 * 中止时说明停在哪一类、哪个 ID 之后和已完成的数量，密文解不开时给出原始提示而不是 MyBatis 夹带 SQL 的长串
 */
class DataReencryptControllerTest {
    private ConfigService configService;
    private UserService userService;
    private MessageBoardService messageBoardService;
    private DataReencryptController controller;

    @BeforeEach
    void setUp() {
        configService = mock(ConfigService.class);
        userService = mock(UserService.class);
        messageBoardService = mock(MessageBoardService.class);
        controller = new DataReencryptController(configService, userService, messageBoardService);
        when(configService.reencryptSecrets()).thenReturn(3);
    }

    @Test
    void walksEveryKindInBatchesAndReportsTheCounts() {
        when(userService.reencryptPiiBatch(0L, 500)).thenReturn(new UserService.PiiBackfillResult(499, 500, 900L));
        when(userService.reencryptPiiBatch(900L, 500)).thenReturn(new UserService.PiiBackfillResult(2, 2, 950L));
        when(userService.reencryptPiiBatch(950L, 500)).thenReturn(new UserService.PiiBackfillResult(0, 0, 950L));
        when(messageBoardService.reencryptBatch(0L, 500)).thenReturn(new MessageBoardService.ReencryptResult(7, 70L));
        when(messageBoardService.reencryptBatch(70L, 500)).thenReturn(new MessageBoardService.ReencryptResult(0, 70L));

        Body body = controller.reencryptData().getBody();

        assertEquals(0, body.getStatus());
        assertEquals(new ReencryptDataResult(3, 501, 7, Map.of()), body.getResult());
    }

    @Test
    void registeredReencryptorsRunAfterTheBuiltInTablesAndAreCountedByName() {
        when(userService.reencryptPiiBatch(0L, 500)).thenReturn(new UserService.PiiBackfillResult(0, 0, 0L));
        when(messageBoardService.reencryptBatch(0L, 500)).thenReturn(new MessageBoardService.ReencryptResult(0, 0L));
        SecretReencryptor books = mock(SecretReencryptor.class);
        when(books.reencryptName()).thenReturn("图书联系人");
        when(books.reencryptBatch(0L, 500)).thenReturn(new SecretReencryptor.Batch(500, 600L));
        when(books.reencryptBatch(600L, 500)).thenReturn(new SecretReencryptor.Batch(4, 610L));
        when(books.reencryptBatch(610L, 500)).thenReturn(new SecretReencryptor.Batch(0, 610L));
        controller.setReencryptors(List.of(books));

        Body body = controller.reencryptData().getBody();

        assertEquals(0, body.getStatus());
        assertEquals(new ReencryptDataResult(3, 0, 0, Map.of("图书联系人", 504)), body.getResult());
    }

    @Test
    void aFailingReencryptorStopsWithItsNameAndCursor() {
        when(userService.reencryptPiiBatch(0L, 500)).thenReturn(new UserService.PiiBackfillResult(0, 0, 0L));
        when(messageBoardService.reencryptBatch(0L, 500)).thenReturn(new MessageBoardService.ReencryptResult(0, 0L));
        SecretReencryptor books = mock(SecretReencryptor.class);
        when(books.reencryptName()).thenReturn("图书联系人");
        when(books.reencryptBatch(0L, 500)).thenReturn(new SecretReencryptor.Batch(500, 600L));
        when(books.reencryptBatch(600L, 500)).thenThrow(new IllegalStateException("boom"));
        controller.setReencryptors(List.of(books));

        Body body = controller.reencryptData().getBody();

        assertEquals(-1, body.getStatus());
        String message = body.getMessage();
        assertTrue(message.contains("停在图书联系人（ID 大于 600 的一批）"), message);
        assertTrue(message.contains("留言 0 条、图书联系人 500 行"), message);
        assertTrue(message.endsWith("原因：boom"), message);
    }

    @Test
    void anUndecryptableRowStopsWithTheKindTheCursorAndThePlainReason() {
        when(userService.reencryptPiiBatch(0L, 500)).thenReturn(new UserService.PiiBackfillResult(500, 500, 900L));
        when(userService.reencryptPiiBatch(eq(900L), anyInt())).thenThrow(new PersistenceException(
                "### Error querying database. ### SQL: SELECT t.id_ ...",
                new SecretDecryptException("解密敏感数据列失败：……", new IllegalStateException("mac check in GCM failed"))));

        Body body = controller.reencryptData().getBody();

        assertEquals(-1, body.getStatus());
        String message = body.getMessage();
        assertTrue(message.contains("停在用户（ID 大于 900 的一批）"), message);
        assertTrue(message.contains("全局设置 3 项、用户 500 个、留言 0 条"), message);
        assertTrue(message.endsWith("原因：解密敏感数据列失败：……"), message);
        assertFalse(message.contains("###"), message);
        verify(messageBoardService, never()).reencryptBatch(anyLong(), anyInt());
    }

    @Test
    void onlyAllPermissionMayRunIt() throws NoSuchMethodException {
        PreAuthorize preAuthorize = DataReencryptController.class.getMethod("reencryptData")
                .getAnnotation(PreAuthorize.class);
        assertEquals("hasAnyAuthority('*')", preAuthorize.value());
    }
}
