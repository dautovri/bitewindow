# store locale: (UI language, region locale, map "lat,lon,span", fish-list place "lat,lon,span", spots)
# spot: name, lat, lon, water (f warm fresh, c cold fresh, s sea), species
L={
"en-US":("en","en_US","45.5,-84.6,5","27.7,-82.7,0.6",[("Lake Okeechobee",26.95,-80.8,"f","largemouthBass"),("Tampa Bay",27.7,-82.55,"s","redDrum"),("Lake Fork",32.84,-95.58,"f","largemouthBass"),("Lake Erie",41.75,-82.6,"c","walleye")]),
"en-CA":("en","en_CA","44.6,-80.2,4","44.6,-79.35,0.6",[("Lake Simcoe",44.43,-79.35,"c","lakeTrout"),("Bay of Quinte",44.15,-77.2,"c","walleye"),("Lake Nipissing",46.28,-79.9,"c","walleye"),("Juan de Fuca Strait",48.3,-123.6,"s","chinookSalmon")]),
"fr-CA":("fr-CA","fr_CA","46.6,-72.6,4","46.2,-72.8,0.6",[("Lac Saint-Pierre",46.2,-72.83,"c","yellowPerch"),("Lac Saint-Jean",48.6,-72.0,"c","walleye"),("Lac Memphrémagog",45.1,-72.27,"c","lakeTrout"),("Baie des Chaleurs",48.0,-65.6,"s","stripedBass")]),
"en-GB":("en-GB","en_GB","54.3,-3.2,3.5","50.7,-1.2,0.6",[("River Wye",52.05,-2.7,"c","northernPike"),("Loch Lomond",56.1,-4.62,"c","northernPike"),("The Solent",50.76,-1.3,"s","europeanSeaBass"),("Windermere",54.37,-2.94,"c","europeanPerch")]),
"en-AU":("en-AU","en_AU","-33.4,151.2,2.5","-34.0,151.2,0.6",[("Lake Eildon",-37.2,145.95,"f","goldenPerch"),("Botany Bay",-33.99,151.18,"s","general"),("Lake Hume",-36.1,147.1,"f","goldenPerch"),("Lake Macquarie",-33.08,151.6,"s","general")]),
"es-MX":("es-419","es_MX","20.4,-103.0,3.5","22.9,-109.9,0.6",[("Lago de Chapala",20.25,-103.0,"f","commonCarp"),("Cabo San Lucas",22.85,-109.88,"s","mahiMahi"),("Presa El Cuchillo",25.7,-99.3,"f","largemouthBass"),("Veracruz",19.2,-96.08,"s","general")]),
"es-ES":("es","es_ES","39.4,-0.4,3.5","36.5,-6.4,0.6",[("Embalse de Mequinenza",41.3,0.1,"f","welsCatfish"),("Bahía de Cádiz",36.53,-6.28,"s","giltheadBream"),("Mar Menor",37.73,-0.78,"s","general"),("Embalse de Alcántara",39.75,-6.7,"f","largemouthBass")]),
"ca":("ca","ca_ES","41.5,1.8,2.5","42.2,3.2,0.6",[("Delta de l'Ebre",40.65,0.85,"s","europeanSeaBass"),("Badia de Roses",42.22,3.2,"s","giltheadBream"),("Embassament de Riba-roja",41.3,0.45,"f","welsCatfish"),("Estany de Banyoles",42.12,2.75,"f","commonCarp")]),
"pt-PT":("pt-PT","pt_PT","38.4,-8.4,3","38.6,-9.3,0.6",[("Barragem do Alqueva",38.3,-7.5,"f","largemouthBass"),("Estuário do Tejo",38.7,-9.05,"s","europeanSeaBass"),("Ria Formosa",37.0,-7.85,"s","giltheadBream"),("Barragem de Castelo de Bode",39.6,-8.25,"f","largemouthBass")]),
"pt-BR":("pt-BR","pt_BR","-23.2,-45.0,3.5","-23.0,-43.2,0.6",[("Represa de Furnas",-20.85,-45.9,"f","general"),("Baía de Guanabara",-22.85,-43.15,"s","general"),("Pantanal, Rio Paraguai",-19.0,-57.65,"f","goldenDorado"),("Lago de Serra da Mesa",-14.0,-48.4,"f","peacockBass")]),
"fr-FR":("fr","fr_FR","47.2,-2.0,3.5","47.5,-3.0,0.6",[("Lac du Der",48.57,4.75,"f","northernPike"),("Golfe du Morbihan",47.57,-2.82,"s","europeanSeaBass"),("Lac d'Annecy",45.86,6.17,"c","arcticChar"),("Étang de Thau",43.4,3.6,"s","giltheadBream")]),
"it":("it","it_IT","45.3,11.0,3","44.1,9.7,0.6",[("Lago di Garda",45.6,10.65,"c","northernPike"),("Laguna di Venezia",45.4,12.3,"s","europeanSeaBass"),("Fiume Po",44.95,11.4,"f","welsCatfish"),("Golfo di Napoli",40.78,14.2,"s","general")]),
"de-DE":("de","de_DE","54.0,11.6,2.8","54.4,10.3,0.6",[("Müritz",53.42,12.7,"c","northernPike"),("Kieler Förde",54.4,10.2,"s","seaTrout"),("Bodensee",47.63,9.35,"c","europeanPerch"),("Chiemsee",47.88,12.45,"c","northernPike")]),
"nl-NL":("nl","nl_NL","52.5,5.0,2","51.75,3.85,0.6",[("IJsselmeer",52.8,5.4,"c","zander"),("Oosterschelde",51.62,3.9,"s","europeanSeaBass"),("Haringvliet",51.78,4.2,"c","northernPike"),("Veluwemeer",52.4,5.7,"c","europeanPerch")]),
"da":("da","da_DK","55.7,10.8,2.8","55.4,10.8,0.6",[("Storebælt",55.35,11.0,"s","seaTrout"),("Silkeborg Langsø",56.18,9.55,"c","northernPike"),("Roskilde Fjord",55.8,12.05,"s","seaTrout"),("Arresø",55.97,12.1,"c","zander")]),
"no":("nb","nb_NO","60.4,10.6,3.5","60.3,5.2,0.6",[("Oslofjorden",59.6,10.6,"s","atlanticCod"),("Mjøsa",60.75,10.95,"c","brownTrout"),("Hardangerfjorden",60.1,6.0,"s","saithe"),("Femunden",62.2,11.9,"c","arcticChar")]),
"sv":("sv","sv_SE","58.9,14.8,4","59.2,18.6,0.6",[("Vättern",58.3,14.55,"c","arcticChar"),("Stockholms skärgård",59.3,18.75,"s","northernPike"),("Vänern",58.9,13.3,"c","atlanticSalmon"),("Mälaren",59.4,16.9,"c","zander")]),
"fi":("fi","fi_FI","62.0,27.0,3.5","60.1,24.9,0.6",[("Päijänne",61.6,25.5,"c","zander"),("Saimaa",61.3,28.2,"c","northernPike"),("Helsingin edusta",60.1,24.95,"s","seaTrout"),("Inarijärvi",69.0,27.9,"c","arcticChar")]),
"pl":("pl","pl_PL","54.0,20.8,3","54.6,18.8,0.6",[("Śniardwy",53.76,21.72,"c","northernPike"),("Zatoka Gdańska",54.5,18.8,"s","seaTrout"),("Zalew Zegrzyński",52.45,21.03,"c","zander"),("Jezioro Solińskie",49.38,22.45,"c","northernPike")]),
"cs":("cs","cs_CZ","49.6,15.2,3","49.0,14.7,0.6",[("Lipno",48.7,14.05,"c","zander"),("Orlík",49.55,14.15,"c","northernPike"),("Rožmberk",49.05,14.77,"c","commonCarp"),("Nové Mlýny",48.87,16.65,"f","welsCatfish")]),
"sk":("sk","sk_SK","48.6,18.6,3","47.9,17.9,0.6",[("Liptovská Mara",49.1,19.52,"c","northernPike"),("Dunaj, Komárno",47.75,18.12,"c","zander"),("Zemplínska šírava",48.79,22.02,"f","commonCarp"),("Oravská priehrada",49.41,19.55,"c","zander")]),
"hu":("hu","hu_HU","47.0,18.4,2.6","46.85,17.8,0.6",[("Balaton",46.85,17.8,"f","zander"),("Tisza-tó",47.6,20.65,"f","welsCatfish"),("Velencei-tó",47.21,18.6,"f","northernPike"),("Duna, Paks",46.62,18.87,"f","asp")]),
"ro":("ro","ro_RO","44.7,28.4,3","44.1,28.8,0.6",[("Delta Dunării",45.1,29.3,"f","northernPike"),("Constanța",44.15,28.7,"s","general"),("Lacul Snagov",44.72,26.17,"f","zander"),("Porțile de Fier",44.68,22.4,"f","welsCatfish")]),
"hr":("hr","hr_HR","44.4,15.6,3","43.4,16.3,0.6",[("Kvarnerski zaljev",44.9,14.4,"s","general"),("Splitski kanal",43.45,16.45,"s","giltheadBream"),("Jezero Peruća",43.8,16.57,"c","general"),("Kopačevo",45.6,18.8,"f","northernPike")]),
"sl-SI":("sl","sl_SI","45.8,14.4,2.4","45.5,13.5,0.6",[("Bohinjsko jezero",46.28,13.86,"c","arcticChar"),("Piranski zaljev",45.52,13.53,"s","europeanSeaBass"),("Ptujsko jezero",46.38,15.92,"c","zander"),("Drava, Maribor",46.56,15.6,"c","grayling")]),
"el":("el","el_GR","38.6,23.4,3","37.8,23.6,0.6",[("Σαρωνικός κόλπος",37.8,23.5,"s","general"),("Λίμνη Πλαστήρα",39.29,21.74,"c","general"),("Θερμαϊκός κόλπος",40.4,22.85,"s","europeanSeaBass"),("Αμβρακικός κόλπος",38.97,20.95,"s","giltheadBream")]),
"tr":("tr","tr_TR","40.6,29.0,3","41.15,29.1,0.6",[("İstanbul Boğazı",41.1,29.06,"s","bluefish"),("Sapanca Gölü",40.72,30.27,"f","northernPike"),("Manyas Gölü",40.2,27.97,"f","commonCarp"),("İzmir Körfezi",38.45,26.9,"s","giltheadBream")]),
"ru":("ru","ru_RU","60.4,31.0,4.5","44.6,37.7,0.6",[("Ладожское озеро",60.8,31.5,"c","zander"),("Рыбинское вдхр.",58.45,38.4,"c","northernPike"),("Волга, Астрахань",46.2,48.0,"f","welsCatfish"),("Сочи",43.55,39.7,"s","general")]),
"uk":("uk","uk_UA","46.6,31.4,3","46.4,30.9,0.6",[("Київське море",50.85,30.5,"c","zander"),("Одеська затока",46.5,30.85,"s","general"),("Кременчуцьке вдхр.",49.3,32.6,"c","northernPike"),("Дніпро, Черкаси",49.47,32.1,"c","asp")]),
"he":("he","he_IL","32.3,35.0,2.4","32.85,34.95,0.6",[("הכנרת",32.82,35.59,"f","general"),("מפרץ חיפה",32.88,35.0,"s","general"),("אשדוד",31.83,34.62,"s","giltheadBream"),("אילת",29.53,34.96,"s","general")]),
"ar-SA":("ar","ar_SA","26.6,50.2,3.5","21.6,39.0,0.6",[("جدة، البحر الأحمر",21.6,39.05,"s","general"),("الخبر",26.3,50.25,"s","orangeSpottedGrouper"),("ينبع",24.05,37.95,"s","general"),("جازان",16.9,42.45,"s","narrowBarredMackerel")]),
"ja":("ja","ja_JP","35.2,136.4,3","35.3,139.7,0.6",[("琵琶湖",35.3,136.1,"f","largemouthBass"),("東京湾",35.5,139.85,"s","japaneseSeabass"),("相模湾",35.2,139.35,"s","japaneseHorseMackerel"),("霞ヶ浦",36.03,140.4,"f","largemouthBass")]),
"ko":("ko","ko_KR","35.4,128.0,3","34.8,128.6,0.6",[("소양호",37.95,127.85,"c","mandarinFish"),("통영 앞바다",34.78,128.45,"s","blackSeabream"),("안동호",36.6,128.8,"f","largemouthBass"),("부산 앞바다",35.1,129.15,"s","japaneseSeabass")]),
"zh-Hans":("zh-Hans","zh_CN","30.8,120.6,3.5","22.4,114.5,0.6",[("千岛湖",29.6,119.0,"f","commonCarp"),("太湖",31.2,120.2,"f","commonCarp"),("舟山",29.95,122.4,"s","japaneseSeabass"),("大亚湾",22.6,114.65,"s","blackSeabream")]),
"zh-Hant":("zh-Hant","zh_TW","24.0,120.9,3","25.2,121.7,0.6",[("日月潭",23.86,120.91,"f","commonCarp"),("基隆外海",25.2,121.75,"s","blackSeabream"),("澎湖",23.55,119.6,"s","general"),("墾丁",21.9,120.8,"s","general")]),
"vi":("vi","vi_VN","10.4,106.8,3.2","12.2,109.3,0.6",[("Hồ Trị An",11.15,107.1,"f","stripedSnakehead"),("Vịnh Hạ Long",20.85,107.15,"s","general"),("Nha Trang",12.2,109.3,"s","general"),("Hồ Dầu Tiếng",11.4,106.35,"f","stripedSnakehead")]),
"th":("th","th_TH","13.6,100.6,3.5","12.8,100.8,0.6",[("เขื่อนศรีนครินทร์",14.6,99.1,"f","giantSnakehead"),("พัทยา",12.9,100.8,"s","general"),("บางปะกง",13.5,100.98,"s","barramundi"),("ภูเก็ต",7.85,98.25,"s","sailfish")]),
"id":("id","id_ID","-6.4,106.8,3","-5.85,106.6,0.6",[("Teluk Jakarta",-6.0,106.8,"s","general"),("Waduk Jatiluhur",-6.53,107.33,"f","general"),("Danau Toba",2.6,98.85,"f","nileTilapia"),("Selat Bali",-8.25,114.45,"s","general")]),
"ms":("ms","ms_MY","3.4,101.6,3.5","5.4,100.2,0.6",[("Tasik Temenggor",5.5,101.35,"f","giantSnakehead"),("Port Dickson",2.5,101.75,"s","general"),("Pulau Pinang",5.4,100.22,"s","barramundi"),("Tasik Kenyir",5.0,102.7,"f","giantSnakehead")]),
"hi":("hi","hi_IN","29.6,79.4,3","18.9,72.7,0.6",[("टिहरी झील",30.42,78.45,"c","goldenMahseer"),("गंगा, ऋषिकेश",30.1,78.3,"c","goldenMahseer"),("गोविंद सागर",31.35,76.5,"f","general"),("मुंबई तट",18.92,72.75,"s","general")]),
"mr-IN":("mr","mr_IN","18.6,73.4,3","18.9,72.7,0.6",[("मुंबई किनारा",18.92,72.75,"s","general"),("उजनी धरण",18.2,75.0,"f","rohu"),("पवना धरण",18.67,73.48,"f","rohu"),("रत्नागिरी",16.98,73.2,"s","general")]),
"gu-IN":("gu","gu_IN","22.2,71.4,4","20.75,71.0,0.6",[("દીવ",20.68,70.98,"s","general"),("ઉકાઈ ડેમ",21.3,73.7,"f","rohu"),("દ્વારકા",22.23,68.9,"s","general"),("સરદાર સરોવર",21.87,73.85,"f","rohu")]),
"bn-BD":("bn","bn_BD","23.0,90.6,3","21.4,91.8,0.6",[("কাপ্তাই হ্রদ",22.6,92.25,"f","rohu"),("কক্সবাজার",21.4,91.9,"s","general"),("পদ্মা নদী",23.6,90.2,"f","rohu"),("মেঘনা নদী",23.2,90.6,"f","catla")]),
"pa-IN":("pa","pa_IN","31.6,75.8,3","31.2,75.1,0.6",[("ਹਰੀਕੇ ਪੱਤਣ",31.15,74.97,"f","rohu"),("ਗੋਬਿੰਦ ਸਾਗਰ",31.35,76.5,"f","general"),("ਰਣਜੀਤ ਸਾਗਰ",32.45,75.75,"f","goldenMahseer"),("ਬਿਆਸ ਦਰਿਆ",31.5,75.3,"f","rohu")]),
"or-IN":("or","or_IN","20.2,85.6,3","19.75,85.8,0.6",[("ଚିଲିକା ହ୍ରଦ",19.7,85.35,"s","barramundi"),("ହୀରାକୁଦ",21.55,83.8,"f","rohu"),("ପୁରୀ",19.78,85.83,"s","general"),("ମହାନଦୀ",20.47,85.8,"f","rohu")]),
"te-IN":("te","te_IN","16.6,81.0,3","17.7,83.35,0.6",[("నాగార్జున సాగర్",16.6,79.25,"f","rohu"),("విశాఖపట్నం",17.7,83.35,"s","general"),("గోదావరి నది",17.0,81.75,"f","catla"),("కొల్లేరు సరస్సు",16.62,81.2,"f","stripedSnakehead")]),
"kn-IN":("kn","kn_IN","13.6,75.4,3.2","14.8,74.1,0.6",[("ಕಾವೇರಿ ನದಿ",12.3,77.2,"f","general"),("ಕಾರವಾರ",14.8,74.08,"s","general"),("ಲಿಂಗನಮಕ್ಕಿ",14.15,74.9,"f","general"),("ಮಂಗಳೂರು",12.85,74.8,"s","general")]),
"ml-IN":("ml","ml_IN","10.0,76.4,3","9.95,76.15,0.6",[("വേമ്പനാട് കായൽ",9.65,76.4,"f","stripedSnakehead"),("കൊച്ചി",9.95,76.2,"s","general"),("ഇടുക്കി ഡാം",9.82,76.95,"f","general"),("കോഴിക്കോട്",11.25,75.75,"s","general")]),
"ta-IN":("ta","ta_IN","10.4,79.2,3.4","9.2,79.2,0.6",[("மேட்டூர் அணை",11.85,77.8,"f","rohu"),("ராமேஸ்வரம்",9.27,79.32,"s","general"),("சென்னை",13.08,80.32,"s","general"),("பூண்டி ஏரி",13.2,79.87,"f","rohu")]),
"ur-PK":("ur","ur_PK","25.2,67.6,3.2","24.75,66.95,0.6",[("کراچی",24.78,66.97,"s","general"),("کینجھر جھیل",24.95,68.05,"f","rohu"),("تربیلا ڈیم",34.15,72.75,"c","general"),("گوادر",25.1,62.35,"s","general")]),
}
if __name__=="__main__" and len(__import__("sys").argv)>1:
    # One language as shell variables, for capture.sh.
    import shlex,sys
    K=sys.argv[1]; u,l,m,f,s=L[K]
    q={"ru":s[0],"ur-PK":s[-1]}.get(K) or next((x for x in s if x[3]=="s"),s[0])
    for n,v in dict(LANGU=u,LOCA=l,MAP=m,FISH=f,PLACE=f"{q[1]},{q[2]},1.1",PICK=f"{q[1]},{q[2]}",SPOT=s[0][0]).items(): print(f"{n}={shlex.quote(v)}")
elif __name__=="__main__":
    import json,os
    S=os.path.dirname(os.path.abspath(__file__)); os.makedirs(f"{S}/seed",exist_ok=True); print(len(L))
    for k,(ui,loc,m,f,sp) in L.items():
        json.dump([dict(name=a,lat=b,lon=c,water=dict(f="warmFreshwater",c="coldFreshwater",s="inshoreSalt")[w],fish=s) for a,b,c,w,s in sp],open(f"{S}/seed/{k}.json","w"),ensure_ascii=False)
