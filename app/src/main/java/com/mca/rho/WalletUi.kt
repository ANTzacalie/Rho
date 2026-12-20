package com.mca.rho

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder

internal object AppSession { var unlocked = false }
internal fun Context.dp(value: Int) = (value * resources.displayMetrics.density).toInt()

open class RhoActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        WindowCompat.setDecorFitsSystemWindows(window, false)
    }

    override fun setContentView(layoutResID: Int) {
        super.setContentView(layoutResID)
        val root = findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        WindowCompat.getInsetsController(window, root).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            val gutter = ((view.width - bars.left - bars.right - dp(560)) / 2).coerceAtLeast(0)
            view.setPadding(bars.left + gutter, bars.top, bars.right + gutter, bars.bottom)
            insets
        }
        root.addOnLayoutChangeListener { view, l, _, r, _, oldL, _, oldR, _ ->
            if (r - l != oldR - oldL) ViewCompat.requestApplyInsets(view)
        }
    }
}

open class WalletActivity : RhoActivity() {
    protected var authenticated = false
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        authenticated = AppSession.unlocked
        if (!authenticated) {
            startActivity(Intent(this, InitActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
            finish()
        }
    }

    protected fun confirmRemoval(id: String, name: String, removed: () -> Unit) {
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.delete_title, name))
            .setMessage(R.string.delete_note)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ ->
                try {
                    MasterDb(this).use { db ->
                        db.reminders(id).forEach { ReminderScheduler.cancel(this, it.id) }
                        db.removeCard(id)
                    }
                    removed()
                } catch (_: Exception) {
                    Toast.makeText(this, R.string.delete_error, Toast.LENGTH_LONG).show()
                }
            }.show()
    }
}

class UserActivity : WalletActivity() {
    private var loading: Job? = null
    private val cards = CardAdapter(
        open = { startActivity(Intent(this, CardActivity::class.java).putExtra("card_id", it.id)) },
        remove = { confirmRemoval(it.id, it.name) { refresh() } }
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!authenticated) return
        setContentView(R.layout.main_activity)
        cards.stateRestorationPolicy = RecyclerView.Adapter.StateRestorationPolicy.PREVENT_WHEN_EMPTY
        findViewById<RecyclerView>(R.id.cardHolder).adapter = cards
        findViewById<View>(R.id.addCard).setOnClickListener {
            startActivity(Intent(this, AddCards::class.java))
        }
    }

    override fun onStart() {
        super.onStart()
        if (authenticated) refresh()
    }

    private fun refresh() {
        loading?.cancel()
        loading = lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    MasterDb(applicationContext).use { db ->
                        db.retrieveAllCards().map {
                            CardSummary(it.id, it.name, it.kind, it.color, it.network, it.number.takeLast(4))
                        }
                    }
                }
            }
            showCards(result)
        }
    }

    private fun showCards(result: Result<List<CardSummary>>) {
        val saved = result.getOrDefault(emptyList())
        val list = findViewById<RecyclerView>(R.id.cardHolder)
        val inserted = cards.itemCount > 0 && saved.size > cards.itemCount
        cards.submitList(saved) { if (inserted) list.scrollToPosition(0) }
        findViewById<View>(R.id.empty).isVisible = saved.isEmpty()
        findViewById<TextView>(R.id.emptyTitle).setText(if (result.isFailure) R.string.wallet_error else R.string.no_cards)
        findViewById<TextView>(R.id.emptyNote).setText(if (result.isFailure) R.string.wallet_retry else R.string.empty_note)
    }
}

private data class CardSummary(
    val id: String, val name: String, val kind: CardKind,
    val color: String, val network: String, val lastFour: String
)

private class CardAdapter(
    private val open: (CardSummary) -> Unit,
    private val remove: (CardSummary) -> Unit
) : ListAdapter<CardSummary, CardAdapter.Row>(object : DiffUtil.ItemCallback<CardSummary>() {
    override fun areItemsTheSame(old: CardSummary, new: CardSummary) = old.id == new.id
    override fun areContentsTheSame(old: CardSummary, new: CardSummary) = old == new
}) {
    class Row(view: View) : RecyclerView.ViewHolder(view) {
        val face: CardFace = view.findViewById(R.id.cardItem)
        val title: TextView = view.findViewById(R.id.cardName)
        val subtitle: TextView = view.findViewById(R.id.cardSubtitle)
    }

    override fun onCreateViewHolder(parent: ViewGroup, type: Int) =
        Row(LayoutInflater.from(parent.context).inflate(R.layout.main_card_inflate, parent, false))

    override fun onBindViewHolder(row: Row, position: Int) {
        val card = getItem(position)
        val context = row.itemView.context
        row.face.bind(card.color, card.kind)
        row.title.text = card.name
        row.subtitle.text = when (card.kind) {
            CardKind.PAYMENT -> context.getString(R.string.payment_summary, card.network, card.lastFour)
            CardKind.NFC_TAG -> context.getString(R.string.nfc_tag)
            CardKind.QR_TEXT -> context.getString(R.string.qr_code)
        }
        row.itemView.setOnClickListener { open(card) }
        row.itemView.setOnLongClickListener { remove(card); true }
    }
}
