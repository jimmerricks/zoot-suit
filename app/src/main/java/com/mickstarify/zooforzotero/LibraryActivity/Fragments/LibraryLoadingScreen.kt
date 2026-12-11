package com.mickstarify.zooforzotero.LibraryActivity.Fragments

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ProgressBar
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import com.mickstarify.zooforzotero.LibraryActivity.ViewModels.LibraryLoadingScreenViewModel
import com.mickstarify.zooforzotero.R

class LibraryLoadingScreen : Fragment() {

    companion object {
        fun newInstance() = LibraryLoadingScreen()
    }

    private lateinit var viewModel: LibraryLoadingScreenViewModel

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.library_loading_screen_fragment, container, false)
    }

    // no menu while loading: LibraryActivity.onCreateOptionsMenu
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewModel =
            ViewModelProvider(requireActivity()).get(LibraryLoadingScreenViewModel::class.java)

        val textView_message = requireView().findViewById<TextView>(R.id.textView_Library_label)
        val progressBar = requireView().findViewById<ProgressBar>(R.id.progressBar_library)

        progressBar.isIndeterminate = true

        viewModel.getLoadingMessage().observe(viewLifecycleOwner) {
            textView_message.text = it
        }
    }

}