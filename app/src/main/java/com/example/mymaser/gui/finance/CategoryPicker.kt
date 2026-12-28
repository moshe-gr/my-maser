package com.example.mymaser.gui.finance

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.CardGiftcard
import androidx.compose.material.icons.outlined.Checkroom
import androidx.compose.material.icons.outlined.ChildCare
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.DirectionsBus
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.FamilyRestroom
import androidx.compose.material.icons.outlined.Gavel
import androidx.compose.material.icons.outlined.Handyman
import androidx.compose.material.icons.outlined.HomeWork
import androidx.compose.material.icons.outlined.LocalAtm
import androidx.compose.material.icons.outlined.LocalHospital
import androidx.compose.material.icons.outlined.LocalMall
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.Percent
import androidx.compose.material.icons.outlined.RealEstateAgent
import androidx.compose.material.icons.outlined.RequestQuote
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.Savings
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.TheaterComedy
import androidx.compose.material.icons.outlined.VolunteerActivism
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.finance.domain.Category
import com.example.mymaser.finance.domain.CategoryFlow
import com.example.mymaser.finance.domain.SortedTxn
import com.example.mymaser.finance.domain.SpendingGroup
import com.example.mymaser.finance.domain.namesCard
import com.example.mymaser.finance.domain.ruleKey
import com.example.mymaser.finance.domain.saysNoName
import com.example.mymaser.finance.domain.shopKey
import com.example.mymaser.gui.components.SwitchRow
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews

@StringRes
private fun Category?.labelRes(): Int = when (this) {
    null -> R.string.finance_category_none
    Category.Groceries -> R.string.finance_category_groceries
    Category.EatingOut -> R.string.finance_category_eating_out
    Category.Home -> R.string.finance_category_home
    Category.Mortgage -> R.string.finance_category_mortgage
    Category.HomeGoods -> R.string.finance_category_home_goods
    Category.Bills -> R.string.finance_category_bills
    Category.Communication -> R.string.finance_category_communication
    Category.Transport -> R.string.finance_category_transport
    Category.Car -> R.string.finance_category_car
    Category.Health -> R.string.finance_category_health
    Category.PersonalCare -> R.string.finance_category_personal_care
    Category.Children -> R.string.finance_category_children
    Category.Education -> R.string.finance_category_education
    Category.Clothing -> R.string.finance_category_clothing
    Category.Shopping -> R.string.finance_category_shopping
    Category.Leisure -> R.string.finance_category_leisure
    Category.Gifts -> R.string.finance_category_gifts
    Category.Judaica -> R.string.finance_category_judaica
    Category.Insurance -> R.string.finance_category_insurance
    Category.Taxes -> R.string.finance_category_taxes
    Category.Loans -> R.string.finance_category_loans
    Category.Fees -> R.string.finance_category_fees
    Category.Donations -> R.string.donations
    Category.Cash -> R.string.finance_category_cash
    Category.OtherSpending -> R.string.finance_category_other_spending
    Category.Salary -> R.string.finance_category_salary
    Category.Benefits -> R.string.finance_category_benefits
    Category.OtherIncome -> R.string.finance_category_other_income
    Category.Savings -> R.string.finance_category_savings
    Category.Transfer -> R.string.finance_category_transfer
    Category.LoanReceived -> R.string.finance_category_loan_received
    Category.CardPayment -> R.string.finance_category_card
}

@Composable
internal fun Category?.label(): String = stringResource(labelRes())

internal fun Category?.icon(): ImageVector = when (this) {
    null -> Icons.AutoMirrored.Outlined.HelpOutline
    Category.Groceries -> Icons.Outlined.ShoppingCart
    Category.EatingOut -> Icons.Outlined.Restaurant
    Category.Home -> Icons.Outlined.HomeWork
    Category.Mortgage -> Icons.Outlined.RealEstateAgent
    Category.HomeGoods -> Icons.Outlined.Handyman
    Category.Bills -> Icons.AutoMirrored.Outlined.ReceiptLong
    Category.Communication -> Icons.Outlined.Wifi
    Category.Transport -> Icons.Outlined.DirectionsBus
    Category.Car -> Icons.Outlined.DirectionsCar
    Category.Health -> Icons.Outlined.LocalHospital
    Category.PersonalCare -> Icons.Outlined.ContentCut
    Category.Children -> Icons.Outlined.ChildCare
    Category.Education -> Icons.Outlined.School
    Category.Clothing -> Icons.Outlined.Checkroom
    Category.Shopping -> Icons.Outlined.LocalMall
    Category.Leisure -> Icons.Outlined.TheaterComedy
    Category.Gifts -> Icons.Outlined.CardGiftcard
    Category.Judaica -> Icons.AutoMirrored.Outlined.MenuBook
    Category.Insurance -> Icons.Outlined.Security
    Category.Taxes -> Icons.Outlined.Gavel
    Category.Loans -> Icons.Outlined.RequestQuote
    Category.Fees -> Icons.Outlined.Percent
    Category.Donations -> Icons.Outlined.VolunteerActivism
    Category.Cash -> Icons.Outlined.LocalAtm
    Category.OtherSpending -> Icons.Outlined.MoreHoriz
    Category.Salary -> Icons.Outlined.Payments
    Category.Benefits -> Icons.Outlined.FamilyRestroom
    Category.OtherIncome -> Icons.Outlined.AccountBalanceWallet
    Category.Savings -> Icons.Outlined.Savings
    Category.Transfer -> Icons.Outlined.SwapHoriz
    Category.LoanReceived -> Icons.Outlined.RequestQuote
    Category.CardPayment -> Icons.Outlined.CreditCard
}

@StringRes
internal fun CategoryFlow.labelRes(): Int = when (this) {
    CategoryFlow.In -> R.string.finance_money_in
    CategoryFlow.Out -> R.string.finance_money_out
    CategoryFlow.Moved -> R.string.finance_moved
    CategoryFlow.Neither -> R.string.finance_not_counted
}

@StringRes
internal fun SpendingGroup.labelRes(): Int = when (this) {
    SpendingGroup.Home -> R.string.finance_group_home
    SpendingGroup.Everyday -> R.string.finance_group_everyday
    SpendingGroup.Family -> R.string.finance_group_family
    SpendingGroup.Money -> R.string.finance_group_money
}

/** Under a heading each: all of a [CategoryFlow], or a [SpendingGroup] of what's spent. */
internal fun List<Category>.byHeading(): Map<Int, List<Category>> =
    groupBy { it.group?.labelRes() ?: it.flow.labelRes() }

/** Lets the user say what a transaction is for, and whether that goes for all of its name. */
@Composable
internal fun CategoryDialog(
    sorted: SortedTxn,
    onChoose: (Category, always: Boolean) -> Unit,
    onLetAppDecide: () -> Unit,
    onDismiss: () -> Unit
) {
    val description = sorted.txn.description
    val hasName = sorted.txn.ruleKey(sorted.kind) != null
    val isOfCard = sorted.category == Category.CardPayment ||
        (sorted.category == null && namesCard(shopKey(description)))
    var chosen by rememberSaveable { mutableStateOf(sorted.category) }
    // One transfer or cheque says little about the next, which may be to someone else. What a card
    // company pays may be a refund the next time.
    var always by rememberSaveable {
        mutableStateOf(
            hasName && !isOfCard && !saysNoName(shopKey(description))
        )
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.finance_category)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (sorted.isDecided) {
                    TextButton(onClick = onLetAppDecide) {
                        Text(stringResource(R.string.finance_category_automatic))
                    }
                }
                CategoryList(
                    sorted,
                    chosen,
                    onChoose = { chosen = it },
                    Modifier.weight(1f, fill = false)
                )
                if (hasName) {
                    SwitchRow(
                        title = stringResource(R.string.finance_category_always),
                        subtitle = statementText(description),
                        checked = always,
                        onCheckedChange = { always = it }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { chosen?.let { onChoose(it, always) } },
                enabled = chosen != null && chosen != Category.CardPayment
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}

@Composable
private fun CategoryList(
    sorted: SortedTxn,
    chosen: Category?,
    onChoose: (Category) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
        val choices = Category.choices(sorted.txn.amount, sorted.kind)
        choices.byHeading().forEach { [heading, categories] ->
            Text(
                stringResource(heading),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 4.dp)
                    .semantics { heading() }
            )
            categories.forEach { category ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .selectable(
                            selected = category == chosen,
                            role = Role.RadioButton,
                            onClick = { onChoose(category) }
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    RadioButton(selected = category == chosen, onClick = null)
                    Icon(category.icon(), contentDescription = null, Modifier.size(20.dp))
                    Text(category.label(), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

@ScreenPreviews
@Composable
private fun CategoryListPreview() {
    MaserPreview { CategoryList(sampleSorted, sampleSorted.category, onChoose = {}) }
}
