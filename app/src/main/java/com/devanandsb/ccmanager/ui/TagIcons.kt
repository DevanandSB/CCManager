package com.devanandsb.ccmanager.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.CurrencyRupee
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.Money
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material.icons.outlined.LocalOffer
import androidx.compose.material.icons.outlined.CardGiftcard
import androidx.compose.material.icons.outlined.Redeem
import androidx.compose.material.icons.outlined.Checkroom
import androidx.compose.material.icons.outlined.Percent
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material.icons.outlined.LocalMall
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.LocalCafe
import androidx.compose.material.icons.outlined.Coffee
import androidx.compose.material.icons.outlined.LocalPizza
import androidx.compose.material.icons.outlined.Fastfood
import androidx.compose.material.icons.outlined.BakeryDining
import androidx.compose.material.icons.outlined.LocalBar
import androidx.compose.material.icons.outlined.LocalGroceryStore
import androidx.compose.material.icons.outlined.LocalPharmacy
import androidx.compose.material.icons.outlined.LocalLaundryService
import androidx.compose.material.icons.outlined.LocalGasStation
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.ElectricCar
import androidx.compose.material.icons.outlined.TwoWheeler
import androidx.compose.material.icons.outlined.Flight
import androidx.compose.material.icons.outlined.Train
import androidx.compose.material.icons.outlined.DirectionsBus
import androidx.compose.material.icons.outlined.Subway
import androidx.compose.material.icons.outlined.Hotel
import androidx.compose.material.icons.outlined.Luggage
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material.icons.outlined.GasMeter
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.Receipt
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Gamepad
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.ConfirmationNumber
import androidx.compose.material.icons.outlined.Nightlife
import androidx.compose.material.icons.outlined.Savings
import androidx.compose.material.icons.outlined.CurrencyExchange
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.MedicalServices
import androidx.compose.material.icons.outlined.LocalHospital
import androidx.compose.material.icons.outlined.Medication
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.Work
import androidx.compose.material.icons.outlined.Business
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Construction
import androidx.compose.material.icons.outlined.FormatPaint
import androidx.compose.material.icons.outlined.Bed
import androidx.compose.material.icons.outlined.Pets
import androidx.compose.material.icons.outlined.ChildCare
import androidx.compose.material.icons.outlined.Celebration
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Laptop
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Gavel
import androidx.compose.ui.graphics.vector.ImageVector

data class TagIconSpec(
    val id: String,
    val label: String,
    val icon: ImageVector,
)

object TagIcons {
    val all: List<TagIconSpec> = listOf(
        TagIconSpec("bank", "Bank", Icons.Outlined.AccountBalance),
        TagIconSpec("qr_scanner", "UPI / QR Scanner", Icons.Outlined.QrCodeScanner),
        TagIconSpec("globe", "Web / Online", Icons.Outlined.Language),
        TagIconSpec("credit_card", "Credit Card", Icons.Outlined.CreditCard),
        TagIconSpec("wallet", "Wallet", Icons.Outlined.AccountBalanceWallet),
        TagIconSpec("rupee", "Rupee", Icons.Outlined.CurrencyRupee),
        TagIconSpec("payments", "Payments", Icons.Outlined.Payments),
        TagIconSpec("cash", "Cash", Icons.Outlined.Money),
        TagIconSpec("shopping_bag", "Shopping Bag", Icons.Outlined.ShoppingBag),
        TagIconSpec("cart", "Shopping Cart", Icons.Outlined.ShoppingCart),
        TagIconSpec("store", "Storefront", Icons.Outlined.Storefront),
        TagIconSpec("offer", "Offer", Icons.Outlined.LocalOffer),
        TagIconSpec("gift", "Gift Card", Icons.Outlined.CardGiftcard),
        TagIconSpec("redeem", "Redeem", Icons.Outlined.Redeem),
        TagIconSpec("clothes", "Apparel", Icons.Outlined.Checkroom),
        TagIconSpec("percent", "Discount", Icons.Outlined.Percent),
        TagIconSpec("mall", "Mall", Icons.Outlined.LocalMall),
        TagIconSpec("restaurant", "Restaurant", Icons.Outlined.Restaurant),
        TagIconSpec("cafe", "Cafe", Icons.Outlined.LocalCafe),
        TagIconSpec("coffee", "Coffee", Icons.Outlined.Coffee),
        TagIconSpec("pizza", "Pizza", Icons.Outlined.LocalPizza),
        TagIconSpec("fastfood", "Fast Food", Icons.Outlined.Fastfood),
        TagIconSpec("bakery", "Bakery", Icons.Outlined.BakeryDining),
        TagIconSpec("bar", "Bar & Drinks", Icons.Outlined.LocalBar),
        TagIconSpec("grocery", "Groceries", Icons.Outlined.LocalGroceryStore),
        TagIconSpec("pharmacy", "Pharmacy", Icons.Outlined.LocalPharmacy),
        TagIconSpec("laundry", "Laundry", Icons.Outlined.LocalLaundryService),
        TagIconSpec("fuel", "Fuel", Icons.Outlined.LocalGasStation),
        TagIconSpec("car", "Car", Icons.Outlined.DirectionsCar),
        TagIconSpec("electric_car", "EV Charger", Icons.Outlined.ElectricCar),
        TagIconSpec("bike", "Bike / Scooter", Icons.Outlined.TwoWheeler),
        TagIconSpec("flight", "Flight", Icons.Outlined.Flight),
        TagIconSpec("train", "Train", Icons.Outlined.Train),
        TagIconSpec("bus", "Bus", Icons.Outlined.DirectionsBus),
        TagIconSpec("subway", "Subway", Icons.Outlined.Subway),
        TagIconSpec("hotel", "Hotel", Icons.Outlined.Hotel),
        TagIconSpec("luggage", "Luggage", Icons.Outlined.Luggage),
        TagIconSpec("map", "Map & Travel", Icons.Outlined.Map),
        TagIconSpec("bolt", "Electricity", Icons.Outlined.Bolt),
        TagIconSpec("water", "Water Bill", Icons.Outlined.WaterDrop),
        TagIconSpec("gas", "Gas Cylinder", Icons.Outlined.GasMeter),
        TagIconSpec("wifi", "Broadband", Icons.Outlined.Wifi),
        TagIconSpec("phone", "Mobile Recharge", Icons.Outlined.Phone),
        TagIconSpec("smartphone", "Smartphone", Icons.Outlined.Smartphone),
        TagIconSpec("tv", "DTH / TV", Icons.Outlined.Tv),
        TagIconSpec("receipt", "Receipt", Icons.Outlined.Receipt),
        TagIconSpec("calendar", "Scheduled Bill", Icons.Outlined.CalendarMonth),
        TagIconSpec("movie", "Cinema", Icons.Outlined.Movie),
        TagIconSpec("gamepad", "Gaming", Icons.Outlined.Gamepad),
        TagIconSpec("esports", "eSports", Icons.Outlined.SportsEsports),
        TagIconSpec("music", "Music", Icons.Outlined.MusicNote),
        TagIconSpec("headphones", "Headphones", Icons.Outlined.Headphones),
        TagIconSpec("ticket", "Events & Tickets", Icons.Outlined.ConfirmationNumber),
        TagIconSpec("nightlife", "Nightlife", Icons.Outlined.Nightlife),
        TagIconSpec("savings", "Savings", Icons.Outlined.Savings),
        TagIconSpec("currency_exchange", "Forex", Icons.Outlined.CurrencyExchange),
        TagIconSpec("gold", "Gold / Precious", Icons.Outlined.AutoAwesome),
        TagIconSpec("medical", "Medical", Icons.Outlined.MedicalServices),
        TagIconSpec("hospital", "Hospital", Icons.Outlined.LocalHospital),
        TagIconSpec("medication", "Medication", Icons.Outlined.Medication),
        TagIconSpec("fitness", "Gym / Fitness", Icons.Outlined.FitnessCenter),
        TagIconSpec("health", "Health & Safety", Icons.Outlined.HealthAndSafety),
        TagIconSpec("school", "School / Fees", Icons.Outlined.School),
        TagIconSpec("book", "Books", Icons.Outlined.Book),
        TagIconSpec("work", "Office & Salary", Icons.Outlined.Work),
        TagIconSpec("business", "Business", Icons.Outlined.Business),
        TagIconSpec("home", "Home & Rent", Icons.Outlined.Home),
        TagIconSpec("build", "Maintenance", Icons.Outlined.Build),
        TagIconSpec("construction", "Repairs", Icons.Outlined.Construction),
        TagIconSpec("paint", "Decor", Icons.Outlined.FormatPaint),
        TagIconSpec("bed", "Furniture", Icons.Outlined.Bed),
        TagIconSpec("pets", "Pets", Icons.Outlined.Pets),
        TagIconSpec("child", "Child Care", Icons.Outlined.ChildCare),
        TagIconSpec("celebration", "Party & Events", Icons.Outlined.Celebration),
        TagIconSpec("camera", "Photography", Icons.Outlined.CameraAlt),
        TagIconSpec("laptop", "Electronics", Icons.Outlined.Laptop),
        TagIconSpec("shield", "Insurance", Icons.Outlined.Shield),
        TagIconSpec("gavel", "Taxes & Legal", Icons.Outlined.Gavel),
    )

    private val byIdMap = all.associateBy { it.id }
    fun find(id: String?): TagIconSpec = byIdMap[id] ?: all.firstOrNull { it.id == "rupee" } ?: all.first()
    fun iconFor(id: String?): ImageVector = find(id).icon
}
