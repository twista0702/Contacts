package org.fossify.contacts.fragments

import android.content.Context
import android.util.AttributeSet
import org.fossify.commons.helpers.TAB_GROUPS
import org.fossify.contacts.activities.MainActivity
import org.fossify.contacts.activities.SimpleActivity
import org.fossify.contacts.databinding.FragmentGroupsBinding
import org.fossify.contacts.databinding.FragmentLayoutBinding
import org.fossify.contacts.dialogs.CreateNewGroupDialog

class GroupsFragment(context: Context, attributeSet: AttributeSet) : MyViewPagerFragment<MyViewPagerFragment.FragmentLayout>(context, attributeSet) {

    private lateinit var binding: FragmentGroupsBinding

    override fun onFinishInflate() {
        super.onFinishInflate()
        binding = FragmentGroupsBinding.bind(this)
        innerBinding = FragmentLayout(FragmentLayoutBinding.bind(binding.root))
        findViewById<android.widget.TextView>(org.fossify.contacts.R.id.fragment_title).setText(org.fossify.contacts.R.string.title_groups)
        findViewById<androidx.recyclerview.widget.RecyclerView>(org.fossify.contacts.R.id.fragment_list).addItemDecoration(
            androidx.recyclerview.widget.DividerItemDecoration(context, androidx.recyclerview.widget.DividerItemDecoration.VERTICAL).apply {
                setDrawable(context.getDrawable(org.fossify.contacts.R.drawable.ios_divider)!!)
            }
        )
    }

    override fun fabClicked() {
        finishActMode()
        showNewGroupsDialog()
    }

    override fun placeholderClicked() {
        showNewGroupsDialog()
    }

    private fun showNewGroupsDialog() {
        CreateNewGroupDialog(activity as SimpleActivity) {
            (activity as? MainActivity)?.refreshContacts(TAB_GROUPS)
        }
    }
}
