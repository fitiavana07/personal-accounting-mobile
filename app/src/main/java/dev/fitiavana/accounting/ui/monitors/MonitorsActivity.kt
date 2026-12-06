package dev.fitiavana.accounting.ui.monitors

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import dev.fitiavana.accounting.R
import dev.fitiavana.accounting.ui.common.UiUtils

/** The monitors: notifications when a contract's token balance on Base goes above an amount. */
class MonitorsActivity : AppCompatActivity() {

    companion object {
        fun intent(context: Context): Intent = Intent(context, MonitorsActivity::class.java)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_monitors)

        UiUtils.setupActionBar(this)
        title = getString(R.string.title_monitors)

        val controller = MonitorsController(this)

        val adapter = MonitorsAdapter(
            onClick = controller::edit,
            onDelete = controller::confirmDelete
        )
        val recycler = findViewById<RecyclerView>(R.id.recycler_monitors).apply {
            layoutManager = LinearLayoutManager(this@MonitorsActivity)
            this.adapter = adapter
        }
        val emptyView = findViewById<View>(R.id.text_monitors_empty)

        controller.viewModel.items.observe(this) { items ->
            adapter.submit(items)
            val hasItems = items.isNotEmpty()
            recycler.visibility = if (hasItems) View.VISIBLE else View.GONE
            emptyView.visibility = if (hasItems) View.GONE else View.VISIBLE
        }

        findViewById<View>(R.id.button_add_monitor).setOnClickListener { controller.add() }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }
}
