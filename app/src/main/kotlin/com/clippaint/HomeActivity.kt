package com.clippaint

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Home screen for Clip Paint.
 *
 * A mobile-first project list: one primary create action followed by compact,
 * full-width recent projects. It deliberately avoids desktop-style grids.
 */
class HomeActivity : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var content: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        edgeToEdge()

        root = FrameLayout(this).apply { setBackgroundColor(T.BG) }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
            isFillViewport = true
        }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
        }
        scroll.addView(content, FrameLayout.LayoutParams(MATCH, WRAP))
        root.addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(root)

        root.setOnApplyWindowInsetsListener { _, insets ->
            content.setPadding(
                dp(20f) + insets.sysLeft(),
                dp(18f) + insets.sysTop(),
                dp(20f) + insets.sysRight(),
                dp(28f) + insets.sysBottom()
            )
            insets
        }
        root.requestApplyInsets()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        content.removeAllViews()
        content.addView(header(), lp(MATCH, WRAP))
        content.addView(createProjectCard(), lp(MATCH, dp(92f)).also {
            it.topMargin = dp(26f)
        })

        val projects = ProjectStore.list(this)
        content.addView(sectionHeader(projects.size), lp(MATCH, WRAP).also {
            it.topMargin = dp(30f)
            it.bottomMargin = dp(12f)
        })

        if (projects.isEmpty()) {
            content.addView(emptyState(), lp(MATCH, WRAP))
        } else {
            projects.forEachIndexed { index, project ->
                content.addView(projectRow(project), lp(MATCH, dp(86f)).also {
                    if (index > 0) it.topMargin = dp(8f)
                })
            }
        }
    }

    private fun header(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val mark = FrameLayout(this).apply {
            background = roundBg(T.SURFACE3, dp(14f).toFloat())
        }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.ic_gms_brush)
            imageTintList = android.content.res.ColorStateList.valueOf(T.TEXT)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = "Clip Paint"
        }
        mark.addView(logo, flp(dp(25f), dp(25f), Gravity.CENTER))
        row.addView(mark, lp(dp(46f), dp(46f)))

        val title = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        title.addView(label(this, "Clip Paint", 22f, T.TEXT, true))
        title.addView(label(this, "DESENHO  ·  ANIMAÇÃO 2D", 10f, T.DIM, true), lp(WRAP, WRAP).also {
            it.topMargin = dp(4f)
        })
        row.addView(title, lpw(0, WRAP, 1f).also {
            it.leftMargin = dp(13f)
        })
        return row
    }

    private fun createProjectCard(): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            background = ripple(roundBg(T.SURFACE2, dp(18f).toFloat()), 0x22FFFFFF)
            isClickable = true
            isFocusable = true
            contentDescription = "Criar novo projeto"
            setOnClickListener {
                startActivity(Intent(this@HomeActivity, NewProjectActivity::class.java))
            }
        }

        val plusBox = FrameLayout(this).apply {
            background = roundBg(T.ACCENT, dp(13f).toFloat())
        }
        val plus = ImageView(this).apply {
            setImageResource(R.drawable.ic_gms_add)
            imageTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }
        plusBox.addView(plus, flp(dp(24f), dp(24f), Gravity.CENTER))
        card.addView(plusBox, lp(dp(48f), dp(48f)))

        val copy = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        copy.addView(label(this, "Criar projeto", 16f, T.TEXT, true))
        copy.addView(label(this, "Começar uma nova tela", 12f, T.DIM), lp(WRAP, WRAP).also {
            it.topMargin = dp(5f)
        })
        card.addView(copy, lpw(0, WRAP, 1f).also {
            it.leftMargin = dp(14f)
        })

        val chevron = ImageView(this).apply {
            setImageResource(R.drawable.ic_gms_add)
            rotation = 0f
            imageTintList = android.content.res.ColorStateList.valueOf(T.DIM)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            alpha = 0.65f
        }
        card.addView(chevron, lp(dp(22f), dp(22f)))
        return card
    }

    private fun sectionHeader(count: Int): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(label(this, "Projetos recentes", 16f, T.TEXT, true),
            lpw(0, WRAP, 1f))
        val caption = when (count) {
            0 -> "0 projetos"
            1 -> "1 projeto"
            else -> "$count projetos"
        }
        row.addView(label(this, caption, 11f, T.DIM))
        return row
    }

    private fun emptyState(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(20f), dp(32f), dp(20f), dp(32f))
            background = roundBg(T.SURFACE, dp(18f).toFloat())
        }
        val icon = ImageView(this).apply {
            setImageResource(R.drawable.ic_gms_folder_open)
            imageTintList = android.content.res.ColorStateList.valueOf(T.DIM)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }
        box.addView(icon, lp(dp(38f), dp(38f)))
        box.addView(label(this, "Ainda não há projetos", 14f, T.TEXT, true),
            lp(WRAP, WRAP).also { it.topMargin = dp(10f) })
        val hint = label(this, "O teu trabalho vai aparecer aqui.", 12f, T.DIM)
        hint.gravity = Gravity.CENTER
        box.addView(hint, lp(WRAP, WRAP).also { it.topMargin = dp(5f) })
        return box
    }

    private fun projectRow(project: Project): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10f), dp(9f), dp(6f), dp(9f))
            background = ripple(roundBg(T.SURFACE, dp(16f).toFloat()), 0x22FFFFFF)
            isClickable = true
            isFocusable = true
            setOnClickListener { openProject(project) }
        }

        val thumb = FrameLayout(this).apply {
            background = roundBg(T.SURFACE3, dp(11f).toFloat())
        }
        val image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = "Miniatura de ${project.name}"
        }
        val thumbnailFile = project.thumb(this)
        if (thumbnailFile.isFile) {
            val bitmap = runCatching { BitmapFactory.decodeFile(thumbnailFile.absolutePath) }.getOrNull()
            if (bitmap != null) {
                image.setImageBitmap(bitmap)
            } else {
                image.setImageResource(R.drawable.ic_gms_brush)
                image.imageTintList = android.content.res.ColorStateList.valueOf(T.DIM)
            }
        } else {
            image.setImageResource(R.drawable.ic_gms_brush)
            image.imageTintList = android.content.res.ColorStateList.valueOf(T.DIM)
            image.setPadding(dp(18f), dp(18f), dp(18f), dp(18f))
        }
        thumb.addView(image, FrameLayout.LayoutParams(MATCH, MATCH))
        row.addView(thumb, lp(dp(66f), dp(66f)))

        val details = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val name = label(this, project.name, 14f, T.TEXT, true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        details.addView(name, lp(MATCH, WRAP))
        val dimensions = label(this, "${project.w} × ${project.h} px  ·  ${project.dpi} dpi", 11f, T.DIM)
        details.addView(dimensions, lp(MATCH, WRAP).also { it.topMargin = dp(4f) })
        val modified = SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(Date(project.modified))
        details.addView(label(this, "Editado ${modified}", 10f, T.DIM),
            lp(MATCH, WRAP).also { it.topMargin = dp(3f) })
        row.addView(details, lpw(0, WRAP, 1f).also {
            it.leftMargin = dp(12f)
            it.rightMargin = dp(4f)
        })

        val more = IconButton(this, R.drawable.ic_gms_more_vert, 38f, 22f)
            .tip("Mais opções")
        more.setOnClickListener { showMenu(more, project) }
        row.addView(more, lp(dp(38f), dp(42f)))
        return row
    }

    private fun openProject(project: Project) {
        startActivity(Intent(this, EditorActivity::class.java).putExtra("id", project.id))
    }

    private fun showMenu(anchor: View, project: Project) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 1, 0, "Renomear")
        menu.menu.add(0, 2, 1, "Duplicar")
        menu.menu.add(0, 3, 2, "Excluir")
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> rename(project)
                2 -> {
                    ProjectStore.duplicate(this, project)
                    refresh()
                }
                3 -> confirmDelete(project)
            }
            true
        }
        menu.show()
    }

    private fun rename(project: Project) {
        val input = EditText(this).apply {
            setText(project.name)
            setSelectAllOnFocus(true)
            setTextColor(T.TEXT)
        }
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Renomear projeto")
            .setView(input)
            .setPositiveButton("Guardar") { _, _ ->
                val nextName = input.text.toString().trim()
                if (nextName.isNotEmpty()) {
                    project.name = nextName
                    ProjectStore.save(this, project)
                    refresh()
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun confirmDelete(project: Project) {
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Eliminar projeto?")
            .setMessage("${project.name} será removido.")
            .setPositiveButton("Eliminar") { _, _ ->
                ProjectStore.delete(this, project)
                refresh()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }
}
