package com.chad.library.adapter.base

import android.view.View
import android.widget.TextView
import androidx.annotation.IdRes
import androidx.recyclerview.widget.RecyclerView

/**
 * Minimal local replacement for the BaseRecyclerViewAdapterHelper 2.x ViewHolder
 * (the original is only published on JitPack, which no longer serves it).
 */
open class BaseViewHolder(view: View) : RecyclerView.ViewHolder(view) {
    private val views = HashMap<Int, View>()
    internal var childClickListener: ((View) -> Unit)? = null

    @Suppress("UNCHECKED_CAST")
    fun <T : View> getView(@IdRes id: Int): T {
        val v = views.getOrPut(id) { itemView.findViewById(id) }
        return v as T
    }

    fun setText(@IdRes id: Int, text: CharSequence?): BaseViewHolder {
        getView<TextView>(id).text = text
        return this
    }

    fun setTextColor(@IdRes id: Int, color: Int): BaseViewHolder {
        getView<TextView>(id).setTextColor(color)
        return this
    }

    fun setVisible(@IdRes id: Int, visible: Boolean): BaseViewHolder {
        getView<View>(id).visibility = if (visible) View.VISIBLE else View.GONE
        return this
    }

    fun addOnClickListener(@IdRes id: Int): BaseViewHolder {
        getView<View>(id).setOnClickListener { v -> childClickListener?.invoke(v) }
        return this
    }
}
