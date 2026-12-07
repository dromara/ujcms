package com.ujcms.cms.core.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * {@link User#addHistoryPassword(String)} keeps the newest {@link User#PASSWORD_MAX_HISTORY} hashes, oldest first.
 */
class UserHistoryPasswordTest {

    @Test
    void historyKeepsTheNewestEntriesOnceFull() {
        User user = new User();
        int total = User.PASSWORD_MAX_HISTORY + 3;
        for (int i = 1; i <= total; i += 1) {
            user.addHistoryPassword("p" + i);
        }
        List<String> history = user.getHistoryPasswordList();
        assertEquals(User.PASSWORD_MAX_HISTORY, history.size());
        assertEquals("p4", history.get(0));
        assertEquals("p" + total, history.get(history.size() - 1));
    }

    @Test
    void historyBelowTheLimitKeepsEverything() {
        User user = new User();
        user.addHistoryPassword("a");
        user.addHistoryPassword("b");
        assertEquals(List.of("a", "b"), user.getHistoryPasswordList());
    }
}
