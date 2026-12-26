// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.fragments

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import butter.droid.MobileButterApplication
import butter.droid.R
import butter.droid.adapters.GenreAdapter
import butter.droid.adapters.decorators.DividerItemDecoration

/** Genre navigation in the mobile catalog. */
class MediaGenreSelectionFragment : Fragment() {
    fun interface Listener {
        fun onGenreSelected(genre: String)
    }

    private var listener: Listener? = null
    private var selectedPosition = 0
    private var recycler: RecyclerView? = null

    fun setListener(value: Listener?) { listener = value }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(R.layout.fragment_media, container, false).also { root ->
            recycler = root.findViewById<RecyclerView>(R.id.recyclerView).also {
                it.layoutManager = LinearLayoutManager(requireContext())
            }
        }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val grid = recycler ?: return
        val provider = MobileButterApplication.getAppContext().component.providerManager().currentMediaProvider
        val genres = provider.getGenres()
        grid.addItemDecoration(DividerItemDecoration(requireContext(), DividerItemDecoration.VERTICAL_LIST, R.drawable.list_divider_nospacing))
        grid.adapter = GenreAdapter(requireContext(), genres, selectedPosition).also { adapter ->
            adapter.setOnItemSelectionListener { _, genre, position ->
                selectedPosition = position
                val callback = listener
                if (callback != null) callback.onGenreSelected(genre.key)
                else parentFragmentManager.setFragmentResult(RESULT_KEY, Bundle().apply { putString(GENRE_KEY, genre.key) })
            }
        }
    }

    override fun onDestroyView() {
        recycler?.adapter = null
        recycler = null
        super.onDestroyView()
    }

    companion object {
        const val RESULT_KEY = "catalog_genre_result"
        const val GENRE_KEY = "catalog_genre"
        @JvmStatic fun newInstance(listener: Listener?) = MediaGenreSelectionFragment().apply {
            setListener(listener)
        }
    }
}
