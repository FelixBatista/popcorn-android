package org.popcorntime.desktop

import org.popcorntime.shared.DiscoveryFilter
import java.awt.GridLayout
import javax.swing.*

/** Native dialogs keep text and password entry usable with the desktop keyboard. */
object DesktopDialogs {
    fun info(message: String) { JOptionPane.showMessageDialog(null, message, "Resolução", JOptionPane.INFORMATION_MESSAGE) }

    fun pin(label: String = "PIN do responsável"): CharArray? {
        val field = JPasswordField(16)
        if (JOptionPane.showConfirmDialog(null, field, label, JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return null
        return field.password
    }

    fun profile(): Pair<String, Int?>? {
        val name = JTextField(20)
        val child = JCheckBox("Perfil infantil")
        val rating = JComboBox(arrayOf(0, 10, 12, 14, 16, 18))
        val form = JPanel(GridLayout(0, 1, 4, 4)).apply {
            add(JLabel("Nome")); add(name); add(child); add(JLabel("Classificação máxima")); add(rating)
        }
        if (JOptionPane.showConfirmDialog(null, form, "Criar perfil", JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION || name.text.isBlank()) return null
        return name.text to if (child.isSelected) rating.selectedItem as Int else null
    }

    fun filters(current: DiscoveryFilter = DiscoveryFilter()): DiscoveryFilter? {
        val genre = JTextField(current.genre.orEmpty(), 18)
        val year = JTextField(current.year.orEmpty(), 18)
        val rating = JTextField(current.certification.orEmpty(), 18)
        val form = JPanel(GridLayout(0, 1, 4, 4)).apply {
            add(JLabel("Gênero")); add(genre); add(JLabel("Ano")); add(year); add(JLabel("Classificação")); add(rating)
        }
        if (JOptionPane.showConfirmDialog(null, form, "Filtrar", JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return null
        fun value(field: JTextField) = field.text.trim().takeIf(String::isNotEmpty)
        return DiscoveryFilter(value(genre), value(year), value(rating))
    }

    fun text(title: String): String? = (JOptionPane.showInputDialog(null, title) as? String)
        ?.trim()?.takeIf(String::isNotBlank)

    fun confirm(message: String): Boolean = JOptionPane.showConfirmDialog(null, message, "Popcorn Time",
        JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE) == JOptionPane.YES_OPTION
}
