// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.fragments.dialog

import android.content.DialogInterface
import android.os.Bundle
import android.os.Environment
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ListView
import android.widget.Toast
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import butter.droid.base.R
import butter.droid.base.adapters.FileArrayAdapter
import butter.droid.base.adapters.models.Option
import java.io.File
import java.lang.ref.WeakReference

/** Browses readable files for a local subtitle. */
class FileSelectorDialogFragment : DialogFragment() {
    fun interface Listener { fun onFileSelected(file: File) }
    private var listener: Listener? = null
    private var list: ListView? = null
    private var directory: File? = null

    @Suppress("DEPRECATION")
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val view = inflater.inflate(R.layout.fragment_dialog_fileselector, container, false)
        list = view.findViewById(android.R.id.list)
        directory = savedInstanceState?.getString(DIRECTORY)?.let(::File)
            ?: Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        fill(requireNotNull(directory))
        return view
    }

    private fun fill(folder: File) {
        directory = folder
        dialog?.setTitle("Current dir: " + folder.name)
        val children = try { folder.listFiles()?.toList().orEmpty() } catch (_: SecurityException) { emptyList() }
        val directories = children.filter(File::isDirectory).map { Option(it.name, "Folder", it.absolutePath) }.sorted()
        val files = children.filter(File::isFile).map { Option(it.name, "File Size: " + it.length(), it.absolutePath) }.sorted()
        val entries = buildList {
            folder.parentFile?.let { add(Option("..", "Parent Directory", it.absolutePath)) }
            addAll(directories)
            addAll(files)
        }
        val adapter = FileArrayAdapter(requireContext(), android.R.layout.simple_list_item_2, entries)
        list?.apply {
            this.adapter = adapter
            setOnItemClickListener { _, _, position, _ ->
                val item = adapter.getItem(position) ?: return@setOnItemClickListener
                val path = item.getPath() ?: return@setOnItemClickListener
                val file = File(path)
                when {
                    file.isDirectory -> fill(file)
                    file.isFile && file.canRead() -> listener?.onFileSelected(file)
                    else -> Toast.makeText(context, "Not accessible", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(DIRECTORY, directory?.absolutePath)
    }
    override fun onDestroyView() { list = null; super.onDestroyView() }
    override fun onDismiss(dialog: DialogInterface) {
        listener = null
        if (active.get() === this) active.clear()
        super.onDismiss(dialog)
    }

    companion object {
        private const val DIRECTORY = "directory"
        private const val TAG = "file_selector"
        private var active = WeakReference<FileSelectorDialogFragment>(null)

        @JvmStatic fun show(manager: FragmentManager, listener: Listener) {
            if (manager.isStateSaved || manager.findFragmentByTag(TAG) != null || active.get()?.isAdded == true) return
            val fragment = FileSelectorDialogFragment().apply { this.listener = listener }
            active = WeakReference(fragment)
            fragment.show(manager, TAG)
        }
        @JvmStatic fun hide() {
            active.get()?.let { if (it.isAdded) it.dismissAllowingStateLoss() }
            active.clear()
        }
    }
}
