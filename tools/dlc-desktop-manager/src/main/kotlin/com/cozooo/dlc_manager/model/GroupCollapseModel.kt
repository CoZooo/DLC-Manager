package com.cozooo.dlc_manager.model

class GroupCollapseModel {
    private val collapsedGroups = LinkedHashSet<String>()
    private val animatingGroups = LinkedHashSet<String>()

    fun clear() {
        collapsedGroups.clear()
        animatingGroups.clear()
    }

    fun isCollapsed(groupKey: String?): Boolean =
        groupKey != null && groupKey in collapsedGroups

    fun isAnimating(groupKey: String?): Boolean =
        groupKey != null && groupKey in animatingGroups

    fun beginCollapse(groupKey: String?): Boolean {
        if (groupKey == null || !animatingGroups.add(groupKey)) return false
        collapsedGroups.add(groupKey)
        return true
    }

    fun beginExpand(groupKey: String?): Boolean {
        if (groupKey == null || !animatingGroups.add(groupKey)) return false
        collapsedGroups.remove(groupKey)
        return true
    }

    fun toggle(groupKey: String?) {
        if (groupKey == null) return
        if (!collapsedGroups.add(groupKey)) collapsedGroups.remove(groupKey)
    }

    fun finishAnimation(groupKey: String?) {
        if (groupKey != null) animatingGroups.remove(groupKey)
    }
}
