package com.peng.ainewshub.ui.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 单栈导航状态机的契约(去底栏后:唯一根页「今天」+ 一条二级页栈)。
 * 纯 JVM:AppNavState 只依赖 Compose 的快照状态,不需要 Robolectric。
 */
class AppNavStateTest {

    @Test
    fun `push 入栈并把转场方向置为前进`() {
        val nav = AppNavState(emptyList<Page>())
        nav.isNavigatingBack = true

        assertTrue(nav.push(Page.More))
        assertTrue(nav.push(Page.Settings))

        assertEquals(listOf(Page.More, Page.Settings), nav.pages)
        assertFalse(nav.isRoot)
        assertFalse(nav.isNavigatingBack)
        assertEquals(Screen.Secondary(Page.Settings, 2L), nav.screen)
    }

    @Test
    fun `栈顶同页重复 push 被去重`() {
        val nav = AppNavState(emptyList<Page>())
        val web = Page.Web("https://e.com", "t")

        assertTrue(nav.push(web))
        assertFalse(nav.push(web))

        assertEquals(listOf(web), nav.pages)
    }

    @Test
    fun `转场进行中拦截用户 push 但允许程序化强制 push`() {
        val nav = AppNavState(emptyList<Page>())
        var transitioning = true
        nav.isTransitioningProvider = { transitioning }

        assertFalse(nav.push(Page.More))
        assertTrue(nav.isRoot)

        assertTrue(nav.push(Page.AiService, ignoreTransitionGuard = true))
        assertEquals(listOf(Page.AiService), nav.pages)

        transitioning = false
        assertTrue(nav.push(Page.More))
        assertEquals(listOf(Page.AiService, Page.More), nav.pages)
    }

    @Test
    fun `同值页面再次入栈分配独立 stateKey`() {
        val nav = AppNavState(emptyList<Page>())

        assertTrue(nav.push(Page.LocalSearch()))
        val firstId = nav.entries.last().id
        assertTrue(nav.push(Page.Hotwords))
        assertTrue(nav.push(Page.LocalSearch()))
        val secondId = nav.entries.last().id

        assertNotEquals(firstId, secondId)
        assertEquals(3, nav.entries.size)
    }

    @Test
    fun `pop 弹栈顶并把转场方向置为返回`() {
        val nav = AppNavState(listOf(Page.More, Page.Settings))

        nav.pop()

        assertEquals(listOf(Page.More), nav.pages)
        assertTrue(nav.isNavigatingBack)
        assertEquals(Screen.Secondary(Page.More, 1L), nav.screen)
    }

    @Test
    fun `栈空时 pop 不动`() {
        // 根页的返回交给系统(退出 App),状态机不得改写转场方向
        val nav = AppNavState(emptyList<Page>())

        nav.pop()

        assertTrue(nav.isRoot)
        assertFalse(nav.isNavigatingBack)
        assertEquals(Screen.RootShell, nav.screen)
    }

    @Test
    fun `popToRoot 清空整条栈并置为返回方向`() {
        val nav = AppNavState(listOf(Page.More, Page.Settings, Page.Web("https://e.com", "t")))

        nav.popToRoot()

        assertTrue(nav.isRoot)
        assertTrue(nav.isNavigatingBack)
        assertEquals(Screen.RootShell, nav.screen)
    }

    @Test
    fun `根页上 popToRoot 不改写转场方向`() {
        val nav = AppNavState(emptyList<Page>())
        nav.isNavigatingBack = true

        nav.popToRoot()

        assertTrue(nav.isNavigatingBack)
    }

    @Test
    fun `replaceWith 从空栈直达目标页`() {
        val nav = AppNavState(emptyList<Page>())
        nav.isNavigatingBack = true

        assertTrue(nav.replaceWith(Page.ReadLater))

        assertEquals(listOf(Page.ReadLater), nav.pages)
        assertFalse(nav.isNavigatingBack)
    }

    @Test
    fun `replaceWith 清空旧栈仅保留目标页`() {
        val nav = AppNavState(listOf(Page.More, Page.Favorites, Page.Web("https://e.com", "t")))

        assertTrue(nav.replaceWith(Page.AiSummaries))

        assertEquals(listOf(Page.AiSummaries), nav.pages)
        assertFalse(nav.isNavigatingBack)
    }

    @Test
    fun `replaceWith 已处于单页目标时去重不动`() {
        val nav = AppNavState(listOf(Page.Favorites))
        val originalId = nav.entries.single().id

        assertFalse(nav.replaceWith(Page.Favorites))

        assertEquals(listOf(Page.Favorites), nav.pages)
        assertEquals(originalId, nav.entries.single().id)
    }

    @Test
    fun `replaceWith 栈顶同页但下层有旧栈时收敛为单页`() {
        val nav = AppNavState(listOf(Page.More, Page.ReadLater))

        assertTrue(nav.replaceWith(Page.ReadLater))

        assertEquals(listOf(Page.ReadLater), nav.pages)
    }

    @Test
    fun `replaceTop 原地替换栈顶并分配新 stateKey 且保留下层列表`() {
        val web1 = Page.Web("https://e.com/1", "A")
        val web2 = Page.Web("https://e.com/2", "B")
        val nav = AppNavState(listOf(Page.ReadLater, web1))
        val listId = nav.entries[0].id
        val firstWebId = nav.entries[1].id

        assertTrue(nav.replaceTop(web2, ignoreTransitionGuard = true))

        assertEquals(listOf(Page.ReadLater, web2), nav.pages)
        assertEquals(listId, nav.entries[0].id)
        assertNotEquals(firstWebId, nav.entries[1].id)
        assertFalse(nav.isNavigatingBack)
    }

    @Test
    fun `replaceTop 栈顶同页去重且空栈退化为入栈`() {
        val web = Page.Web("https://e.com/1", "A")
        val nav = AppNavState(emptyList<Page>())

        assertTrue(nav.replaceTop(web, ignoreTransitionGuard = true))
        val id = nav.entries.single().id
        assertFalse(nav.replaceTop(web, ignoreTransitionGuard = true))
        assertEquals(id, nav.entries.single().id)
    }

    @Test
    fun `popSplitList 在双栏二级页加详情形态下连弹两层`() {
        val web = Page.Web("https://e.com/1", "A")
        val nav = AppNavState(listOf(Page.More, Page.ReadLater, web))

        nav.popSplitList()

        assertEquals(listOf(Page.More), nav.pages)
        assertTrue(nav.isNavigatingBack)

        val hnComments = Page.HackerNewsComments(
            com.peng.ainewshub.data.model.HackerNewsStory(id = 1, title = "HN")
        )
        val navHn = AppNavState(listOf(Page.Sources, Page.HackerNews, hnComments))
        navHn.popSplitList()
        assertEquals(listOf(Page.Sources), navHn.pages)
    }

    @Test
    fun `popSplitList 仅根页加 Web 或非 Web 栈顶时退化为单弹`() {
        val navRootWeb = AppNavState(listOf(Page.Web("https://e.com/1", "A")))
        navRootWeb.popSplitList()
        assertTrue(navRootWeb.isRoot)
        assertTrue(navRootWeb.isNavigatingBack)

        val navTwoLists = AppNavState(listOf(Page.More, Page.Settings))
        navTwoLists.popSplitList()
        assertEquals(listOf(Page.More), navTwoLists.pages)
    }

    @Test
    fun `连续入栈与双栏替换期间所有活跃 stateKey 严格大于零且互不重复`() {
        val nav = AppNavState(emptyList<Page>())
        val hn = Page.HackerNews
        val comments1 = Page.HackerNewsComments(com.peng.ainewshub.data.model.HackerNewsStory(1, "S1"))
        val comments2 = Page.HackerNewsComments(com.peng.ainewshub.data.model.HackerNewsStory(2, "S2"))
        val web = Page.Web("https://e.com/1", "A")

        nav.push(Page.Sources)
        nav.push(hn)
        nav.push(comments1)
        nav.replaceTop(comments2, ignoreTransitionGuard = true)
        nav.push(web)

        val ids = nav.entries.map { it.id }
        assertTrue(ids.all { it > Screen.RootShell.stateKey })
        assertEquals(ids.size, ids.distinct().size)
    }
}
