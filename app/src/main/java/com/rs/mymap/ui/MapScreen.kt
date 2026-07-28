package com.rs.mymap.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsBike
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.*
import com.google.maps.android.PolyUtil
import com.google.maps.android.SphericalUtil
import com.google.maps.android.compose.*
import com.rs.mymap.R
import com.rs.mymap.data.api.RetrofitClient
import com.rs.mymap.utils.LocationUtils
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class TravelMode {
    CAR, MOTORCYCLE
}

@Composable
fun MapScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val apiKey = context.getString(R.string.google_maps_key)
    val snackbarHostState = remember { SnackbarHostState() }

    // States
    var originInput by remember { mutableStateOf("") }
    var destinationInput by remember { mutableStateOf("") }
    
    var originLocation by remember { mutableStateOf<LatLng?>(null) }
    var destinationLocation by remember { mutableStateOf<LatLng?>(null) }
    
    var travelMode by remember { mutableStateOf(TravelMode.CAR) }
    var useToll by remember { mutableStateOf(true) }
    
    var routePoints by remember { mutableStateOf<List<LatLng>>(emptyList()) }
    var distanceInfo by remember { mutableStateOf("") }
    var durationInfo by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }

    // Navigation States
    var isNavigating by remember { mutableStateOf(false) }
    var currentNavPosition by remember { mutableStateOf<LatLng?>(null) }
    var navBearing by remember { mutableStateOf(0f) }

    // Navigation Arrow Icon - Lazy initialization to avoid crash
    var navArrowIcon by remember { mutableStateOf<BitmapDescriptor?>(null) }

    // Singosari, Malang coordinates (Center)
    val singosari = remember { LatLng(-7.892, 112.665) }

    val cameraPositionState = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(singosari, 15f)
    }

    // Permission Launcher
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        if (permissions[Manifest.permission.ACCESS_FINE_LOCATION] == true) {
            scope.launch {
                val loc = LocationUtils.getCurrentLocation(context)
                if (loc != null) {
                    originLocation = loc
                    originInput = "Lokasi Saya"
                    cameraPositionState.animate(CameraUpdateFactory.newLatLngZoom(loc, 15f))
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            val loc = LocationUtils.getCurrentLocation(context)
            if (loc != null) {
                originLocation = loc
                originInput = "Lokasi Saya"
                cameraPositionState.position = CameraPosition.fromLatLngZoom(loc, 15f)
            }
        } else {
            permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }

    // Helper to display route
    fun displayRoute(route: com.rs.mymap.data.model.Route) {
        val encodedPolyline = route.overviewPolyline.points
        val decodedPoints = PolyUtil.decode(encodedPolyline)
        
        if (decodedPoints.isNotEmpty()) {
            routePoints = decodedPoints
            
            if (route.legs.isNotEmpty()) {
                distanceInfo = route.legs[0].distance.text
                durationInfo = route.legs[0].duration.text
            }

            val bounds = LatLngBounds.builder().apply {
                decodedPoints.forEach { include(it) }
            }.build()
            
            scope.launch {
                // Ensure map is ready for animation
                delay(500)
                cameraPositionState.animate(CameraUpdateFactory.newLatLngBounds(bounds, 150))
            }
        }
    }

    // Route Fetcher
    fun fetchRoute(origin: LatLng, destination: LatLng, mode: TravelMode, avoidTolls: Boolean) {
        scope.launch {
            isLoading = true
            try {
                val api = RetrofitClient.getDirectionsApiService(context)
                val apiMode = if (mode == TravelMode.CAR) "driving" else "two_wheeler"
                val avoid = if (avoidTolls) "tolls" else null
                
                val response = api.getDirections(
                    origin = "${origin.latitude},${origin.longitude}",
                    destination = "${destination.latitude},${destination.longitude}",
                    mode = apiMode,
                    avoid = avoid,
                    apiKey = apiKey
                )

                if (response.status == "OK" && response.routes.isNotEmpty()) {
                    displayRoute(response.routes[0])
                } else {
                    val msg = response.errorMessage ?: "Rute tidak ditemukan."
                    snackbarHostState.showSnackbar(msg)
                    routePoints = emptyList()
                    distanceInfo = ""
                    durationInfo = ""
                }
            } catch (e: Exception) {
                Log.e("MapScreen", "Error fetching directions", e)
                snackbarHostState.showSnackbar("Gagal memuat rute.")
            } finally {
                isLoading = false
            }
        }
    }

    // Navigation Simulation Logic
    fun startNavigation() {
        if (routePoints.isEmpty()) return
        isNavigating = true
        scope.launch {
            try {
                for (i in 0 until routePoints.size) {
                    if (!isNavigating) break
                    
                    val point = routePoints[i]
                    currentNavPosition = point
                    
                    if (i < routePoints.size - 1) {
                        val nextPoint = routePoints[i + 1]
                        navBearing = SphericalUtil.computeHeading(point, nextPoint).toFloat()
                    }

                    cameraPositionState.animate(
                        CameraUpdateFactory.newCameraPosition(
                            CameraPosition.Builder()
                                .target(point)
                                .zoom(18f)
                                .bearing(navBearing)
                                .tilt(45f)
                                .build()
                        ),
                        800
                    )
                    delay(1000)
                }
                if (isNavigating) {
                    snackbarHostState.showSnackbar("Anda telah sampai di tujuan.")
                }
            } catch (e: Exception) {
                Log.e("MapScreen", "Navigation error", e)
            } finally {
                isNavigating = false
                currentNavPosition = null
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        modifier = modifier.fillMaxSize()
    ) { padding ->
        Box(modifier = Modifier.padding(padding).fillMaxSize()) {
            GoogleMap(
                modifier = Modifier.fillMaxSize(),
                cameraPositionState = cameraPositionState,
                properties = MapProperties(isMyLocationEnabled = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED),
                uiSettings = MapUiSettings(myLocationButtonEnabled = false, zoomControlsEnabled = true),
                contentPadding = PaddingValues(bottom = if (routePoints.isNotEmpty()) 320.dp else 120.dp, end = 10.dp),
                onMapLoaded = {
                    // Initialize icon only when map is loaded to avoid crash
                    if (navArrowIcon == null) {
                        navArrowIcon = bitmapDescriptorFromVector(context, R.drawable.ic_navigation_arrow)
                    }
                }
            ) {
                if (!isNavigating) {
                    originLocation?.let {
                        Marker(
                            state = MarkerState(position = it),
                            title = "Asal",
                            icon = BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_RED)
                        )
                    }

                    destinationLocation?.let {
                        Marker(
                            state = MarkerState(position = it),
                            title = "Tujuan",
                            icon = BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_AZURE)
                        )
                    }
                }

                if (routePoints.isNotEmpty()) {
                    Polyline(
                        points = routePoints,
                        color = if (travelMode == TravelMode.CAR) Color(0xFF1976D2) else Color(0xFF388E3C),
                        width = 14f
                    )
                }

                currentNavPosition?.let { pos ->
                    navArrowIcon?.let { icon ->
                        Marker(
                            state = MarkerState(position = pos),
                            icon = icon,
                            rotation = navBearing,
                            anchor = androidx.compose.ui.geometry.Offset(0.5f, 0.5f),
                            flat = true
                        )
                    }
                }
            }

            if (!isNavigating) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                        .align(Alignment.TopCenter),
                    shape = RoundedCornerShape(12.dp),
                    elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        TextField(
                            value = originInput,
                            onValueChange = { originInput = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("Lokasi asal (atau 'Lokasi Saya')") },
                            leadingIcon = { Icon(Icons.Default.MyLocation, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                            singleLine = true,
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                disabledContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent
                            )
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        TextField(
                            value = destinationInput,
                            onValueChange = { destinationInput = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("Cari lokasi tujuan...") },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = {
                                scope.launch {
                                    isLoading = true
                                    val originLatLng = if (originInput.lowercase() == "lokasi saya") {
                                        LocationUtils.getCurrentLocation(context)
                                    } else {
                                        LocationUtils.getLatLngFromAddress(context, originInput)
                                    }
                                    val destLatLng = LocationUtils.getLatLngFromAddress(context, destinationInput)
                                    
                                    if (originLatLng != null && destLatLng != null) {
                                        originLocation = originLatLng
                                        destinationLocation = destLatLng
                                        fetchRoute(originLatLng, destLatLng, travelMode, if (travelMode == TravelMode.CAR) !useToll else true)
                                    } else {
                                        snackbarHostState.showSnackbar("Lokasi tidak valid.")
                                    }
                                    isLoading = false
                                }
                            }),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                disabledContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent
                            )
                        )
                        if (isLoading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                    }
                }
            }

            if (!isNavigating) {
                FloatingActionButton(
                    onClick = {
                        scope.launch {
                            if (originInput.isNotBlank() && originInput.lowercase() != "lokasi saya") {
                                val loc = LocationUtils.getLatLngFromAddress(context, originInput)
                                loc?.let {
                                    originLocation = it
                                    cameraPositionState.animate(CameraUpdateFactory.newLatLngZoom(it, 17f))
                                } ?: snackbarHostState.showSnackbar("Alamat tidak ditemukan.")
                            } else {
                                val location = LocationUtils.getCurrentLocation(context)
                                if (location != null) {
                                    originLocation = location
                                    originInput = "Lokasi Saya"
                                    cameraPositionState.animate(CameraUpdateFactory.newLatLngZoom(location, 17f))
                                } else {
                                    snackbarHostState.showSnackbar("Gagal mendapatkan lokasi GPS.")
                                }
                            }
                        }
                    },
                    containerColor = Color.White,
                    contentColor = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(bottom = if (routePoints.isNotEmpty()) 320.dp else 32.dp, end = 16.dp)
                        .size(56.dp),
                    shape = CircleShape
                ) {
                    Icon(Icons.Default.MyLocation, contentDescription = "Lokasi Saya")
                }
            }

            AnimatedVisibility(
                visible = routePoints.isNotEmpty() && !isNavigating,
                enter = slideInVertically(initialOffsetY = { it }, animationSpec = tween(500)),
                exit = slideOutVertically(targetOffsetY = { it }),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    elevation = CardDefaults.cardElevation(12.dp)
                ) {
                    Column(modifier = Modifier.padding(20.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(text = "Ringkasan Perjalanan", style = MaterialTheme.typography.labelLarge, color = Color.Gray)
                                Text(text = "$distanceInfo", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                                Text(text = "Estimasi: $durationInfo", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
                                
                                if (travelMode == TravelMode.CAR) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(checked = useToll, onCheckedChange = { 
                                            useToll = it
                                            originLocation?.let { start -> destinationLocation?.let { end -> fetchRoute(start, end, TravelMode.CAR, !it) } }
                                        })
                                        Text("Lewat Tol", style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                            }
                            
                            Row(
                                modifier = Modifier
                                    .background(Color(0xFFF5F5F5), RoundedCornerShape(12.dp))
                                    .padding(4.dp)
                            ) {
                                IconButton(
                                    onClick = { 
                                        travelMode = TravelMode.MOTORCYCLE
                                        originLocation?.let { start -> destinationLocation?.let { end -> fetchRoute(start, end, TravelMode.MOTORCYCLE, true) } }
                                    },
                                    modifier = Modifier
                                        .background(if (travelMode == TravelMode.MOTORCYCLE) Color.White else Color.Transparent, RoundedCornerShape(8.dp))
                                        .clip(RoundedCornerShape(8.dp))
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.DirectionsBike, contentDescription = "Motor", tint = if (travelMode == TravelMode.MOTORCYCLE) Color(0xFF388E3C) else Color.Gray)
                                }
                                IconButton(
                                    onClick = { 
                                        travelMode = TravelMode.CAR
                                        originLocation?.let { start -> destinationLocation?.let { end -> fetchRoute(start, end, TravelMode.CAR, !useToll) } }
                                    },
                                    modifier = Modifier
                                        .background(if (travelMode == TravelMode.CAR) Color.White else Color.Transparent, RoundedCornerShape(8.dp))
                                        .clip(RoundedCornerShape(8.dp))
                                ) {
                                    Icon(Icons.Default.DirectionsCar, contentDescription = "Mobil", tint = if (travelMode == TravelMode.CAR) Color(0xFF1976D2) else Color.Gray)
                                }
                            }
                        }
                        
                        Spacer(modifier = Modifier.height(12.dp))
                        HorizontalDivider(color = Color(0xFFEEEEEE))
                        Spacer(modifier = Modifier.height(12.dp))
                        
                        Button(
                            onClick = { startNavigation() },
                            modifier = Modifier.fillMaxWidth().height(54.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.Navigation, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Mulai Navigasi", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Exit Navigation Button
            AnimatedVisibility(
                visible = isNavigating,
                enter = fadeIn() + slideInVertically(initialOffsetY = { it }),
                exit = fadeOut() + slideOutVertically(targetOffsetY = { it }),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(32.dp)
            ) {
                Button(
                    onClick = { 
                        isNavigating = false
                        currentNavPosition = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    shape = RoundedCornerShape(28.dp),
                    modifier = Modifier.height(56.dp).padding(horizontal = 24.dp)
                ) {
                    Icon(Icons.Default.Close, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Keluar Navigasi", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

private fun bitmapDescriptorFromVector(context: Context, @DrawableRes vectorResId: Int): BitmapDescriptor? {
    return try {
        val drawable = ContextCompat.getDrawable(context, vectorResId) ?: return null
        drawable.setBounds(0, 0, drawable.intrinsicWidth, drawable.intrinsicHeight)
        val bitmap = Bitmap.createBitmap(drawable.intrinsicWidth, drawable.intrinsicHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.draw(canvas)
        BitmapDescriptorFactory.fromBitmap(bitmap)
    } catch (e: Exception) {
        Log.e("MapScreen", "Error creating bitmap from vector", e)
        null
    }
}
