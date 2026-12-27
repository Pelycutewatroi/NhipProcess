package vn.nhip

import org.junit.Assert.*
import org.junit.Test

class ViewTest {
    private val a=App("vn.probe","Mẫu",10123,Origin.USER,false,true,false,1,"id")
    private val custom=Facet.defaults+Facet.SYSTEM

    @Test fun applyingDefaultsKeepsTheCustomFilter() {
        val saved=rememberFilter(Facet.defaults,custom,null)
        assertEquals(custom,saved)
        assertEquals(custom,rememberFilter(custom,Facet.defaults,saved))
        assertEquals(custom,rememberFilter(custom,Facet.defaults,null))
        assertEquals(custom,rememberFilter(Facet.defaults,Facet.defaults,saved))
    }
    @Test fun viewsNeverReplaceTheSavedFilter() {
        assertEquals(custom,ViewMode.RUNNING.preset(custom))
        assertEquals(Facet.rules,ViewMode.RULES.preset(custom))
        assertFalse(Facet.SYSTEM in ViewMode.STOPPED.preset(custom))
    }
    @Test fun stoppedAndRuleViewsPickTheirRows() {
        val stopped=Row(a.copy(stopped=true),emptyList())
        val disabled=Row(a.copy(enabled=false),emptyList())
        val idle=Row(a,emptyList())
        for(row in listOf(stopped,disabled)) {
            assertTrue(ViewMode.STOPPED.accepts(row))
            assertTrue(row.shown(ViewMode.STOPPED.preset(Facet.defaults)))
            assertFalse(ViewMode.RULES.accepts(row))
        }
        assertFalse(ViewMode.STOPPED.accepts(idle))
        assertTrue(ViewMode.RULES.accepts(Row(a,emptyList(),"LIMIT")))
    }
}
