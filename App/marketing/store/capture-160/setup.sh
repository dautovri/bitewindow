U=$1; APP=$2
xcrun simctl boot $U; xcrun simctl bootstatus $U -b >/dev/null
xcrun simctl spawn $U defaults write -g AppleLocale -string en_US; xcrun simctl spawn $U defaults write -g AppleLanguages -array en-US
xcrun simctl shutdown $U; xcrun simctl boot $U; xcrun simctl bootstatus $U -b >/dev/null
xcrun simctl status_bar $U override --time 9:41 --dataNetwork wifi --wifiMode active --wifiBars 3 --cellularMode active --cellularBars 4 --batteryState charged --batteryLevel 100 --operatorName ""
xcrun simctl install $U $APP
