package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.model.AppCategory
import com.example.data.model.StoreApp
import com.example.data.model.UiState
import com.example.ui.components.AppStoreCard
import com.example.ui.components.EmptyStoreView
import com.example.ui.components.FeaturedAppBannerCard
import com.example.ui.components.KyroBrandHeader
import com.example.ui.components.StoreErrorView
import com.example.ui.viewmodel.StoreViewModel
import com.google.firebase.Timestamp

@Composable
fun HomeScreen(
    storeViewModel: StoreViewModel,
    onOpenSearch: () -> Unit,
    onOpenAppDetail: (String) -> Unit,
    onOpenPublish: () -> Unit,
    modifier: Modifier = Modifier
) {
    val appsState by storeViewModel.appsState.collectAsStateWithLifecycle()
    val selectedCategory by storeViewModel.selectedCategory.collectAsStateWithLifecycle()
    val visibleLimit by storeViewModel.visibleLimit.collectAsStateWithLifecycle()

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                KyroBrandHeader()
                Spacer(modifier = Modifier.height(14.dp))
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(onClick = onOpenSearch)
                        .testTag("home_search_bar"),
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(16.dp),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outline
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = stringResource(R.string.nav_search),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = stringResource(R.string.search_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Categories Row
        item {
            Column {
                SectionHeader(title = stringResource(R.string.section_categories))
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item {
                        FilterChip(
                            selected = selectedCategory == null,
                            onClick = { storeViewModel.selectCategory(null) },
                            label = { Text(stringResource(R.string.cat_all)) },
                            modifier = Modifier.testTag("category_chip_all")
                        )
                    }
                    items(AppCategory.entries) { category ->
                        FilterChip(
                            selected = selectedCategory == category,
                            onClick = { storeViewModel.selectCategory(category) },
                            label = { Text(stringResource(category.labelRes)) },
                            modifier = Modifier.testTag("category_chip_${category.name.lowercase()}")
                        )
                    }
                }
            }
        }

        when (val state = appsState) {
            is UiState.Loading -> {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }
            }
            is UiState.Error -> {
                item {
                    StoreErrorView(
                        message = state.message,
                        onRetry = { storeViewModel.retryLoad() }
                    )
                }
            }
            is UiState.Success -> {
                val allApps = state.data
                val filteredApps = if (selectedCategory == null) {
                    allApps
                } else {
                    allApps.filter { it.categoryEnum() == selectedCategory }
                }

                if (filteredApps.isEmpty()) {
                    item {
                        EmptyStoreView(onPublishClick = onOpenPublish)
                    }
                } else {
                    val featuredApps = filteredApps.filter { it.featured }.ifEmpty {
                        filteredApps.sortedByDescending { it.averageRating }.take(5)
                    }
                    val newestApps = filteredApps.sortedByDescending {
                        it.createdAt ?: Timestamp(0, 0)
                    }.take(10)
                    val mostDownloaded = filteredApps.sortedByDescending {
                        it.downloadCount
                    }.take(10)
                    val topRated = filteredApps.sortedWith(
                        compareByDescending<StoreApp> { it.averageRating }
                            .thenByDescending { it.ratingCount }
                    ).take(10)

                    // 1. Featured Apps
                    item {
                        SectionHeader(title = stringResource(R.string.section_featured))
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(featuredApps, key = { "feat_${it.id}" }) { app ->
                                FeaturedAppBannerCard(
                                    app = app,
                                    onClick = { onOpenAppDetail(app.id) }
                                )
                            }
                        }
                    }

                    // 2. Newest Apps
                    item {
                        HorizontalAppSection(
                            title = stringResource(R.string.section_newest),
                            apps = newestApps,
                            keyPrefix = "newest",
                            onOpenAppDetail = onOpenAppDetail
                        )
                    }

                    // 3. Most Downloaded
                    item {
                        HorizontalAppSection(
                            title = stringResource(R.string.section_most_downloaded),
                            apps = mostDownloaded,
                            keyPrefix = "downloads",
                            onOpenAppDetail = onOpenAppDetail
                        )
                    }

                    // 4. Top Rated
                    item {
                        HorizontalAppSection(
                            title = stringResource(R.string.section_top_rated),
                            apps = topRated,
                            keyPrefix = "rated",
                            onOpenAppDetail = onOpenAppDetail
                        )
                    }

                    // 5. All Published Apps (Paginated)
                    item {
                        SectionHeader(title = stringResource(R.string.section_all_apps))
                    }
                    val paginated = filteredApps.take(visibleLimit)
                    items(paginated, key = { "all_${it.id}" }) { app ->
                        AppStoreCard(
                            app = app,
                            onClick = { onOpenAppDetail(app.id) },
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                    }

                    if (filteredApps.size > paginated.size) {
                        item {
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center
                            ) {
                                OutlinedButton(
                                    onClick = { storeViewModel.loadMoreApps() },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("load_more_apps_button")
                                ) {
                                    Text(text = stringResource(R.string.action_retry))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
    )
}

@Composable
private fun HorizontalAppSection(
    title: String,
    apps: List<StoreApp>,
    keyPrefix: String,
    onOpenAppDetail: (String) -> Unit
) {
    Column {
        SectionHeader(title = title)
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(apps, key = { "${keyPrefix}_${it.id}" }) { app ->
                AppStoreCard(
                    app = app,
                    onClick = { onOpenAppDetail(app.id) },
                    compactHorizontal = true
                )
            }
        }
    }
}
