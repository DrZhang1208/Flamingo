package yos.music.player.ui.widgets.basic

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlClashDialogActionsLayoutTest {

    @Test
    fun shortPositiveAndNegativeLabelsSitSideBySide() {
        assertTrue(shouldPlaceDialogActionsSideBySide("确定", "取消"))
        assertTrue(shouldPlaceDialogActionsSideBySide("创建并添加", "取消"))
        assertTrue(shouldPlaceDialogActionsSideBySide("Save", "Cancel"))
    }

    @Test
    fun singleOrLongLabelsStackVertically() {
        assertFalse(shouldPlaceDialogActionsSideBySide("关闭", null))
        assertFalse(shouldPlaceDialogActionsSideBySide(null, "取消"))
        assertFalse(shouldPlaceDialogActionsSideBySide("确认删除全部歌曲", "取消"))
    }
}
