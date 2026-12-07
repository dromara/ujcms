package com.ujcms.cms.ext.web.api;

import com.ujcms.cms.ext.domain.VoteOption;
import com.ujcms.common.web.exception.Http400Exception;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 投票提交的选项（D188）与编辑时的票数调整（D194）。
 */
class VoteCastParamsTest {
    private static List<Long> ids(Object options) {
        VoteController.VoteParams params = new VoteController.VoteParams();
        params.setOptions(options);
        return params.getOptionIds();
    }

    @Test
    void multiSelectArrayKeepsEveryOption() {
        // Jackson 把 JSON 数组解析为 List：多选投票的每一项都要计票
        assertEquals(List.of(11L, 12L, 13L), ids(List.of("11", "12", "13")));
        assertEquals(List.of(11L, 12L), ids(List.of(11L, 12L)));
        assertEquals(List.of(11L, 12L), ids(new String[]{"11", "12"}));
        assertEquals(List.of(11L, 12L), ids("11,12"));
        assertEquals(List.of(11L), ids("11"));
        assertEquals(List.of(11L), ids(11));
    }

    @Test
    void duplicatesCountOnce() {
        assertEquals(List.of(11L, 12L), ids(List.of("11", "12", "11")));
    }

    @Test
    void invalidValuesAre400NotServerErrors() {
        assertThrows(Http400Exception.class, () -> ids(List.of("x")));
        assertThrows(Http400Exception.class, () -> ids("1,,x"));
        assertThrows(Http400Exception.class, () -> ids(java.util.Map.of("a", 1)));
    }

    @Test
    void savedCountKeepsBallotsCastWhileEditing() {
        VoteOption option = new VoteOption();
        option.setCount(10);
        option.setOriginalCount(10);
        // 打开编辑框时 10 票，期间访客又投了 3 票：操作员没改票数，保存后仍是 13
        assertEquals(13, option.countToSave(13));
        // 操作员把 10 改成 15：加上期间的 3 票是 18
        option.setCount(15);
        assertEquals(18, option.countToSave(13));
        // 没有载入时的票数（不是控制台发来的）：保持库中的值
        option.setOriginalCount(null);
        assertEquals(13, option.countToSave(13));
        // 不会减到负数
        option.setCount(0);
        option.setOriginalCount(20);
        assertEquals(0, option.countToSave(13));
    }
}
