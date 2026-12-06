package com.chad.library.adapter.base

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.IdRes
import androidx.annotation.LayoutRes
import androidx.recyclerview.widget.RecyclerView

/**
 * Minimal local replacement for BaseRecyclerViewAdapterHelper 2.x BaseQuickAdapter,
 * covering only what the demo uses.
 */
abstract class BaseQuickAdapter<T, K : BaseViewHolder>(@LayoutRes private val layoutResId: Int) :
    RecyclerView.Adapter<K>() {

    var data: MutableList<T> = ArrayList()
        private set
    protected lateinit var mContext: Context
        private set
    private var mRecyclerView: RecyclerView? = null
    private var mChildClickListener: ((BaseQuickAdapter<*, *>, View, Int) -> Unit)? = null

    fun setNewData(list: List<T>?) {
        data = when (list) {
            null -> ArrayList()
            is MutableList<T> -> list
            else -> ArrayList(list)
        }
        notifyDataSetChanged()
    }

    fun bindToRecyclerView(rv: RecyclerView) {
        mRecyclerView = rv
    }

    fun getViewByPosition(position: Int, @IdRes viewId: Int): View? =
        mRecyclerView?.findViewHolderForAdapterPosition(position)?.itemView?.findViewById(viewId)

    fun setOnItemChildClickListener(l: (BaseQuickAdapter<*, *>, View, Int) -> Unit) {
        mChildClickListener = l
    }

    override fun getItemCount(): Int = data.size

    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        super.onAttachedToRecyclerView(recyclerView)
        if (mRecyclerView == null) mRecyclerView = recyclerView
    }

    @Suppress("UNCHECKED_CAST")
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): K {
        mContext = parent.context
        val view = LayoutInflater.from(mContext).inflate(layoutResId, parent, false)
        return BaseViewHolder(view) as K
    }

    override fun onBindViewHolder(holder: K, position: Int) {
        holder.childClickListener = { v ->
            val pos = holder.adapterPosition
            if (pos != RecyclerView.NO_POSITION) mChildClickListener?.invoke(this, v, pos)
        }
        convert(holder, data[position])
    }

    override fun onBindViewHolder(holder: K, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) {
            onBindViewHolder(holder, position)
        } else {
            holder.childClickListener = { v ->
                val pos = holder.adapterPosition
                if (pos != RecyclerView.NO_POSITION) mChildClickListener?.invoke(this, v, pos)
            }
            convertPayloads(holder, data[position], payloads)
        }
    }

    protected abstract fun convert(helper: K, item: T)

    protected open fun convertPayloads(helper: K, item: T, payloads: MutableList<Any>) {}
}
