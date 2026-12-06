// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.plugin.statement

/** Order of day/month in a numeric date such as 03/04/2026, decided once per file. */
internal enum class DateOrder {
    DayFirst,
    MonthFirst,
}
