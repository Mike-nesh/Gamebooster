package com.thapp.gamebooster.shared.catalog

import android.content.Context
import androidx.annotation.StringRes
import com.thapp.gamebooster.core.operation.CatalogTextKey
import com.thapp.gamebooster.presentation.catalog.resourceId as legacyResourceId

@StringRes
fun CatalogTextKey.resourceId(): Int = this.legacyResourceId()

fun Context.catalogText(key: CatalogTextKey): String = getString(key.resourceId())
