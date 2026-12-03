package com.v2ray.ang.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.databinding.ActivitySumrakAddSubscriptionBinding
import com.v2ray.ang.extension.toast
import com.v2ray.ang.extension.toastError
import com.v2ray.ang.handler.AngConfigManager
import com.v2ray.ang.util.Utils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SumrakAddSubscriptionActivity : HelperBaseActivity() {

    private val binding by lazy {
        ActivitySumrakAddSubscriptionBinding.inflate(layoutInflater)
    }

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch(Dispatchers.IO) {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@launch
            val text = bytes.toString(Charsets.UTF_8)
            withContext(Dispatchers.Main) {
                binding.etSubLink.setText(text)
                importPayload(text.trim())
            }
        }
    }

  private val scanQr = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val scan = result.data?.getStringExtra("SCAN_RESULT").orEmpty()
        if (scan.isNotBlank()) {
            binding.etSubLink.setText(scan)
            importPayload(scan)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)

        binding.btnBack.setOnClickListener { finish() }
        binding.btnAddSub.setOnClickListener {
            importPayload(binding.etSubLink.text?.toString().orEmpty().trim())
        }
        binding.btnFromClipboard.setOnClickListener {
            val clip = Utils.getClipboard(this)
            if (clip.isNullOrBlank()) {
                toastError(R.string.toast_failure)
                return@setOnClickListener
            }
            binding.etSubLink.setText(clip)
            importPayload(clip)
        }
        binding.btnFromQr.setOnClickListener {
            scanQr.launch(Intent(this, ScannerActivity::class.java))
        }
        binding.btnFromFile.setOnClickListener {
            pickFile.launch(arrayOf("*/*"))
        }
    }

    private fun importPayload(server: String) {
        if (server.isBlank()) {
            toastError(R.string.toast_failure)
            return
        }
        showLoading()
        lifecycleScope.launch(Dispatchers.IO) {
            val (count, countSub) = AngConfigManager.importBatchConfig(
                server,
                AppConfig.DEFAULT_SUBSCRIPTION_ID,
                true,
            )
            withContext(Dispatchers.Main) {
                hideLoading()
                when {
                    count > 0 -> {
                        toast(getString(R.string.title_import_config_count, count))
                        setResult(RESULT_OK)
                        finish()
                    }
                    countSub > 0 -> {
                        toast(getString(R.string.sumrax_import_sub_result, getString(R.string.sumrax_home_my_subscription), countSub))
                        setResult(RESULT_OK)
                        finish()
                    }
                    else -> toastError(R.string.toast_failure)
                }
            }
        }
    }
}