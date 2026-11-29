// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.android

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/** Display only: round the magnitude up without changing the stored amount. */
internal fun journalAmount(value: BigDecimal): String {
    val symbols = DecimalFormatSymbols(Locale.forLanguageTag("ru")).apply { groupingSeparator = '\u00a0' }
    return DecimalFormat("#,##0", symbols).format(value.setScale(0, RoundingMode.UP))
}
