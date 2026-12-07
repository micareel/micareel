@file:Suppress("unused", "UNUSED_PARAMETER")

package androidx.fragment.app

import android.content.Context

open class Fragment {
    open fun getContext(): Context? = null
    open fun requireContext(): Context = Context()
    open fun getActivity(): FragmentActivity? = null
    open fun requireActivity(): FragmentActivity = FragmentActivity()
    open fun getChildFragmentManager(): FragmentManager = FragmentManager()
    open fun getParentFragmentManager(): FragmentManager = FragmentManager()
    open fun dismiss() {}
    open fun dismissAllowingStateLoss() {}
}

open class DialogFragment : Fragment() {
    open fun show(manager: FragmentManager, tag: String?) {}
    open fun showNow(manager: FragmentManager, tag: String?) {}
    open fun show(transaction: FragmentTransaction, tag: String?): Int = 0
}

open class FragmentTransaction {
    open fun add(fragment: Fragment, tag: String?): FragmentTransaction = this
    open fun replace(containerViewId: Int, fragment: Fragment): FragmentTransaction = this
    open fun remove(fragment: Fragment): FragmentTransaction = this
    open fun commit(): Int = 0
    open fun commitAllowingStateLoss(): Int = 0
    open fun commitNow() {}
}

open class FragmentManager {
    open fun beginTransaction(): FragmentTransaction = FragmentTransaction()
    open fun findFragmentByTag(tag: String?): Fragment? = null
    open fun findFragmentById(id: Int): Fragment? = null
    open fun getFragments(): List<Fragment> = emptyList()
    open fun popBackStack() {}
    open fun executePendingTransactions(): Boolean = false
}
