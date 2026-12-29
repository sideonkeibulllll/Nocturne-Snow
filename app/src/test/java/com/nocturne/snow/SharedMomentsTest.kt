package com.nocturne.snow

import com.nocturne.snow.data.SharedMoment
import com.nocturne.snow.data.canDeleteSharedMoment
import com.nocturne.snow.data.isSharedMomentVisible
import com.nocturne.snow.data.parseMomentIds
import com.nocturne.snow.data.splitSharedMomentMedia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedMomentsTest {

    private fun moment(
        owner: Long = 1L,
        author: Long? = null,
        visibility: String = SharedMoment.VISIBILITY_PUBLIC,
        tags: String = "",
        members: String = "",
    ) = SharedMoment(
        authorMemberId = author,
        authorName = "作者",
        authorTint = "qinglan",
        ownerMemberId = owner,
        text = "内容",
        visibility = visibility,
        visibleTagIds = tags,
        visibleMemberIds = members,
        createdAt = 1L,
    )

    @Test
    fun `public moment is visible to every member`() {
        val m = moment(owner = 1L, author = 1L, visibility = SharedMoment.VISIBILITY_PUBLIC)
        assertTrue(isSharedMomentVisible(m, 1L, emptySet()))
        assertTrue(isSharedMomentVisible(m, 2L, emptySet()))
    }

    @Test
    fun `private moment is only visible to owner and author`() {
        val m = moment(owner = 1L, author = 2L, visibility = SharedMoment.VISIBILITY_PRIVATE)
        assertTrue(isSharedMomentVisible(m, 1L, emptySet()))
        assertTrue(isSharedMomentVisible(m, 2L, emptySet()))
        assertFalse(isSharedMomentVisible(m, 3L, setOf(9L)))
    }

    @Test
    fun `selected moment is visible via member list or tag`() {
        val byMember = moment(owner = 1L, visibility = SharedMoment.VISIBILITY_SELECTED, members = "2, 3")
        assertTrue(isSharedMomentVisible(byMember, 2L, emptySet()))
        assertFalse(isSharedMomentVisible(byMember, 4L, emptySet()))
        // 创建者自己永远可见
        assertTrue(isSharedMomentVisible(byMember, 1L, emptySet()))

        val byTag = moment(owner = 1L, visibility = SharedMoment.VISIBILITY_SELECTED, tags = "5,7")
        assertTrue(isSharedMomentVisible(byTag, 4L, setOf(7L)))
        assertFalse(isSharedMomentVisible(byTag, 4L, setOf(6L)))
    }

    @Test
    fun `selected moment with empty audience is only visible to self`() {
        val m = moment(owner = 1L, visibility = SharedMoment.VISIBILITY_SELECTED)
        assertTrue(isSharedMomentVisible(m, 1L, setOf(1L)))
        assertFalse(isSharedMomentVisible(m, 2L, setOf(1L)))
    }

    @Test
    fun `parse ids ignores blanks and junk`() {
        assertEquals(setOf(1L, 3L), parseMomentIds("1, 3, ,x"))
        assertEquals(emptySet<Long>(), parseMomentIds(""))
    }

    @Test
    fun `media split trims blank lines`() {
        assertEquals(listOf("a.jpg", "b.jpg"), splitSharedMomentMedia("a.jpg\n\n b.jpg \n"))
        assertEquals(emptyList<String>(), splitSharedMomentMedia(""))
    }

    @Test
    fun `member authored moment can only be deleted by that member`() {
        val m = moment(owner = 1L, author = 2L)
        assertTrue(canDeleteSharedMoment(m, 2L))
        assertFalse(canDeleteSharedMoment(m, 1L))
        assertFalse(canDeleteSharedMoment(m, 3L))
    }

    @Test
    fun `contact authored moment can only be deleted by world owner`() {
        val m = moment(owner = 1L, author = null)
        assertTrue(canDeleteSharedMoment(m, 1L))
        assertFalse(canDeleteSharedMoment(m, 2L))
    }

    @Test
    fun `moment published as another member is not deletable by publisher`() {
        val m = moment(owner = 1L, author = 2L)
        assertFalse(canDeleteSharedMoment(m, 1L))
        assertTrue(canDeleteSharedMoment(m, 2L))
    }
}
