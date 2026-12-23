package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default Estonian stop words matching Apache Lucene's `EstonianAnalyzer.getDefaultStopSet()`.
 */
public val EstonianStopWords: Set<String> = setOf(
    "all", "alla", "allapoole", "allpool", "alt", "altpoolt", "eel", "eespool", "enne",
    "hommikupoole", "hoolimata", "ilma", "kaudu", "keset", "kesk", "kohe", "koos", "kuhupoole",
    "kuni", "kuspool", "kustpoolt", "kõige", "käsikäes", "lappi", "ligi", "läbi", "mööda", "paitsi",
    "peale", "pealepoole", "pealpool", "pealt", "pealtpoolt", "piki", "pikku", "piku", "pikuti",
    "põiki", "pärast", "päri", "risti", "sealpool", "sealtpoolt", "seespool", "seltsis",
    "siiapoole", "siinpool", "siitpoolt", "sinnapoole", "sissepoole", "taga", "tagantpoolt",
    "tagapidi", "tagapool", "taha", "tahapoole", "teispool", "teispoole", "tänu", "tükkis",
    "vaatamata", "vastu", "väljapoole", "väljaspool", "väljastpoolt", "õhtupoole", "ühes",
    "ühestükis", "ühestükkis", "ülalpool", "ülaltpoolt", "üle", "ülespoole", "ülevalpool",
    "ülevaltpoolt", "ümber", "ümbert", "aegu", "aegus", "alguks", "algul", "algule", "algult",
    "alguni", "all", "alla", "alt", "alul", "alutsi", "arvel", "asemel", "asemele", "eel", "eeli",
    "ees", "eesotsas", "eest", "eestotsast", "esitsi", "ette", "etteotsa", "haaval", "heaks",
    "hoolimata", "hulgas", "hulgast", "hulka", "jalgu", "jalus", "jalust", "jaoks", "jooksul",
    "juurde", "juures", "juurest", "jälil", "jälile", "järel", "järele", "järelt", "järgi",
    "kaasas", "kallal", "kallale", "kallalt", "kamul", "kannul", "kannule", "kannult", "kaudu",
    "kaupa", "keskel", "keskele", "keskelt", "keskis", "keskpaiku", "kestel", "kestes", "kilda",
    "killas", "killast", "kimpu", "kimpus", "kiuste", "kohal", "kohale", "kohalt", "kohaselt",
    "kohe", "kohta", "koos", "korral", "kukil", "kukile", "kukilt", "kulul", "kõrva", "kõrval",
    "kõrvale", "kõrvalt", "kõrvas", "kõrvast", "käekõrval", "käekõrvale", "käekõrvalt", "käes",
    "käest", "kätte", "külge", "küljes", "küljest", "küüsi", "küüsis", "küüsist", "ligi", "ligidal",
    "ligidale", "ligidalt", "aegu", "aegus", "alguks", "algul", "algule", "algult", "alguni", "all",
    "alla", "alt", "alul", "alutsi", "arvel", "asemel", "asemele", "eel", "eeli", "ees", "eesotsas",
    "eest", "eestotsast", "esitsi", "ette", "etteotsa", "haaval", "heaks", "hoolimata", "hulgas",
    "hulgast", "hulka", "jalgu", "jalus", "jalust", "jaoks", "jooksul", "juurde", "juures",
    "juurest", "jälil", "jälile", "järel", "järele", "järelt", "järgi", "kaasas", "kallal",
    "kallale", "kallalt", "kamul", "kannul", "kannule", "kannult", "kaudu", "kaupa", "keskel",
    "keskele", "keskelt", "keskis", "keskpaiku", "kestel", "kestes", "kilda", "killas", "killast",
    "kimpu", "kimpus", "kiuste", "kohal", "kohale", "kohalt", "kohaselt", "kohe", "kohta", "koos",
    "korral", "kukil", "kukile", "kukilt", "kulul", "kõrva", "kõrval", "kõrvale", "kõrvalt",
    "kõrvas", "kõrvast", "käekõrval", "käekõrvale", "käekõrvalt", "käes", "käest", "kätte", "külge",
    "küljes", "küljest", "küüsi", "küüsis", "küüsist", "ligi", "ligidal", "ligidale", "ligidalt",
    "lool", "läbi", "lähedal", "lähedale", "lähedalt", "man", "mant", "manu", "meelest", "mööda",
    "nahas", "nahka", "nahkas", "najal", "najale", "najalt", "nõjal", "nõjale", "otsa", "otsas",
    "otsast", "paigale", "paigu", "paiku", "peal", "peale", "pealt", "perra", "perrä", "pidi",
    "pihta", "piki", "pikku", "pool", "poole", "poolest", "poolt", "puhul", "puksiiris", "pähe",
    "päralt", "päras", "pärast", "päri", "ringi", "ringis", "risust", "saadetusel", "saadik",
    "saatel", "saati", "seas", "seast", "sees", "seest", "sekka", "seljataga", "seltsi", "seltsis",
    "seltsist", "sisse", "slepis", "suhtes", "šlepis", "taga", "tagant", "tagantotsast",
    "tagaotsas", "tagaselja", "tagasi", "tagast", "tagutsi", "taha", "tahaotsa", "takka", "tarvis",
    "tasa", "tuuri", "tuuris", "tõttu", "tükkis", "uhal", "vaatamata", "vahel", "vahele", "vahelt",
    "vahepeal", "vahepeale", "vahepealt", "vahetsi", "varal", "varale", "varul", "vastas",
    "vastast", "vastu", "veerde", "veeres", "viisi", "võidu", "võrd", "võrdki", "võrra", "võrragi",
    "väel", "väele", "vältel", "väärt", "väärtki", "äärde", "ääre", "ääres", "äärest", "ühes",
    "üle", "ümber", "ümbert", "a", "abil", "aina", "ainult", "alalt", "alates", "alati", "alles",
    "b", "c", "d", "e", "eales", "ealeski", "edasi", "edaspidi", "eelkõige", "eemal", "ei", "eks",
    "end", "enda", "enese", "ennem", "esialgu", "f", "g", "h", "hoopis", "i", "iganes", "igatahes",
    "igati", "iial", "iialgi", "ikka", "ikkagi", "ilmaski", "iseenda", "iseenese", "iseenesest",
    "isegi", "j", "jah", "ju", "juba", "juhul", "just", "järelikult", "k", "ka", "kah", "kas",
    "kasvõi", "keda", "kestahes", "kogu", "koguni", "kohati", "kokku", "kuhu", "kuhugi", "kuidagi",
    "kuidas", "kunagi", "kus", "kusagil", "kusjuures", "kuskil", "kust", "kõigepealt", "küll", "l",
    "liiga", "lisaks", "m", "miks", "mil", "millal", "millalgi", "mispärast", "mistahes",
    "mistõttu", "mitte", "muide", "muidu", "muidugi", "muist", "mujal", "mujale", "mujalt",
    "mõlemad", "mõnda", "mõne", "mõnikord", "n", "nii", "niikaua", "niimoodi", "niipaljuke",
    "niisama", "niisiis", "niivõrd", "nõnda", "nüüd", "o", "omaette", "omakorda", "omavahel",
    "ometi", "p", "palju", "paljuke", "palju-palju", "peaaegu", "peagi", "peamiselt", "pigem",
    "pisut", "praegu", "päris", "r", "rohkem", "s", "samas", "samuti", "seal", "sealt", "sedakorda",
    "sedapuhku", "seega", "seejuures", "seejärel", "seekord", "seepärast", "seetõttu",
    "sellepärast", "seni", "sestap", "siia", "siiani", "siin", "siinkohal", "siis", "siiski",
    "siit", "sinna", "suht", "š", "z", "ž", "t", "teel", "teineteise", "tõesti", "täiesti", "u",
    "umbes", "v", "w", "veel", "veelgi", "vist", "võibolla", "võib-olla", "väga", "vähemalt",
    "välja", "väljas", "väljast", "õ", "ä", "ära", "ö", "ü", "ühtlasi", "üksi", "ükskõik", "ülal",
    "ülale", "ülalt", "üles", "ülesse", "üleval", "ülevalt", "ülimalt", "üsna", "x", "y", "aga",
    "ega", "ehk", "ehkki", "elik", "ellik", "enge", "ennegu", "ent", "et", "ja", "justkui", "kui",
    "kuid", "kuigi", "kuivõrd", "kuna", "kuni", "kut", "mistab", "muudkui", "nagu", "nigu", "ning",
    "olgugi", "otsekui", "otsenagu", "selmet", "sest", "sestab", "vaid", "või", "aa", "adaa",
    "adjöö", "ae", "ah", "ahaa", "ahah", "ah-ah-ah", "ah-haa", "ahoi", "ai", "aidaa", "aidu-raidu",
    "aih", "aijeh", "aituma", "aitäh", "aitüma", "ammuu", "amps", "ampsti", "aptsih", "ass", "at",
    "ata", "at-at-at", "atsih", "atsihh", "auh", "bai-bai", "bingo", "braavo", "brr", "ee", "eeh",
    "eh", "ehee", "eheh", "eh-eh-hee", "eh-eh-ee", "ehei", "ehh", "ehhee", "einoh", "ena", "ennäe",
    "ennäh", "fuh", "fui", "fuih", "haa", "hah", "hahaa", "hah-hah-hah", "halleluuja", "hallo",
    "halloo", "hass", "hee", "heh", "he-he-hee", "hei", "heldeke(ne)", "heureka", "hihii",
    "hip-hip-hurraa", "hmh", "hmjah", "hoh-hoh-hoo", "hohoo", "hoi", "hollallaa", "hoo", "hoplaa",
    "hopp", "hops", "hopsassaa", "hopsti", "hosianna", "huh", "huidii", "huist", "hurjah", "hurjeh",
    "hurjoh", "hurjuh", "hurraa", "huu", "hõhõh", "hõi", "hõissa", "hõissassa", "hõk", "hõkk",
    "häh", "hä-hä-hää", "hüvasti", "ih-ah-haa", "ih-ih-hii", "ii-ha-ha", "issake", "issakene",
    "isver", "jaa-ah", "ja-ah", "jaah", "janäe", "jeeh", "jeerum", "jeever", "jessas", "jestas",
    "juhhei", "jumalaga", "jumalime", "jumaluke", "jumalukene", "jutas", "kaaps", "kaapsti",
    "kaasike", "kae", "kalps", "kalpsti", "kannäe", "kanäe", "kappadi", "kaps", "kapsti", "karkõmm",
    "karkäuh", "karkääks", "karkääksti", "karmauh", "karmauhti", "karnaps", "karnapsti",
    "karniuhti", "karpartsaki", "karpauh", "karpauhti", "karplauh", "karplauhti", "karprauh",
    "karprauhti", "karsumdi", "karsumm", "kartsumdi", "kartsumm", "karviuh", "karviuhti", "kaske",
    "kassa", "kauh", "kauhti", "keh", "keksti", "kepsti", "khe", "khm", "kih", "kiiks", "kiiksti",
    "kiis", "kiiss", "kikerii", "kikerikii", "kili", "kilk", "kilk-kõlk", "kilks", "kilks-kolks",
    "kilks-kõlks", "kill", "killadi", "killadi|-kolladi", "killadi-kõlladi", "killa-kolla",
    "killa-kõlla", "kill-kõll", "kimps-komps", "kipp", "kips-kõps", "kiriküüt", "kirra-kõrra",
    "kirr-kõrr", "kirts", "klaps", "klapsti", "klirdi", "klirr", "klonks", "klops", "klopsti",
    "kluk", "klu-kluu", "klõks", "klõksti", "klõmdi", "klõmm", "klõmpsti", "klõnks", "klõnksti",
    "klõps", "klõpsti", "kläu", "kohva-kohva", "kok", "koks", "koksti", "kolaki", "kolk", "kolks",
    "kolksti", "koll", "kolladi", "komp", "komps", "kompsti", "kop", "kopp", "koppadi", "kops",
    "kopsti", "kossu", "kotsu", "kraa", "kraak", "kraaks", "kraaps", "kraapsti", "krahh", "kraks",
    "kraksti", "kraps", "krapsti", "krauh", "krauhti", "kriiks", "kriiksti", "kriips",
    "kriips-kraaps", "kripa-krõpa", "krips-kraps", "kriuh", "kriuks", "kriuksti", "kromps", "kronk",
    "kronks", "krooks", "kruu", "krõks", "krõksti", "krõpa", "krõps", "krõpsti", "krõuh", "kräu",
    "kräuh", "kräuhti", "kräuks", "kss", "kukeleegu", "kukku", "kuku", "kulu", "kurluu", "kurnäu",
    "kuss", "kussu", "kõks", "kõksti", "kõldi", "kõlks", "kõlksti", "kõll", "kõmaki", "kõmdi",
    "kõmm", "kõmps", "kõpp", "kõps", "kõpsadi", "kõpsat", "kõpsti", "kõrr", "kõrra-kõrra", "kõss",
    "kõtt", "kõõksti", "kärr", "kärts", "kärtsti", "käuks", "käuksti", "kääga", "kääks", "kääksti",
    "köh", "köki-möki", "köksti", "laks", "laksti", "lampsti", "larts", "lartsti", "lats", "latsti",
    "leelo", "legoo", "lehva", "liiri-lõõri", "lika-lõka", "likat-lõkat", "limpsti", "lips",
    "lipsti", "lirts", "lirtsaki", "lirtsti", "lonksti", "lops", "lopsti", "lorts", "lortsti",
    "luks", "lups", "lupsti", "lurts", "lurtsti", "lõks", "lõksti", "lõmps", "lõmpsti", "lõnks",
    "lõnksti", "lärts", "lärtsti", "läts", "lätsti", "lörts", "lörtsti", "lötsti", "lööps",
    "lööpsti", "marss", "mats", "matsti", "mauh", "mauhti", "mh", "mhh", "mhmh", "miau", "mjaa",
    "mkm", "m-mh", "mnjaa", "mnjah", "moens", "mulks", "mulksti", "mull-mull", "mull-mull-mull",
    "muu", "muuh", "mõh", "mõmm", "mäh", "mäts", "mäu", "mää", "möh", "möh-öh-ää", "möö", "müh-müh",
    "mühüh", "müks", "müksti", "müraki", "mürr", "mürts", "mürtsaki", "mürtsti", "mütaku",
    "müta-mäta", "müta-müta", "müt-müt", "müt-müt-müt", "müts", "mütsti", "mütt", "naa", "naah",
    "nah", "naks", "naksti", "nanuu", "naps", "napsti", "nilpsti", "nipsti", "nirr", "niuh",
    "niuh-näuh", "niuhti", "noh", "noksti", "nolpsti", "nonoh", "nonoo", "nonäh", "noo", "nooh",
    "nooks", "norr", "nurr", "nuuts", "nõh", "nõhh", "nõka-nõka", "nõks", "nõksat-nõksat",
    "nõks-nõks", "nõksti", "nõõ", "nõõh", "näeh", "näh", "nälpsti", "nämm-nämm", "näpsti", "näts",
    "nätsti", "näu", "näuh", "näuhti", "näuks", "näuksti", "nääh", "nääks", "nühkat-nühkat", "oeh",
    "oh", "ohh", "ohhh", "oh-hoi", "oh-hoo", "ohoh", "oh-oh-oo", "oh-oh-hoo", "ohoi", "ohoo", "oi",
    "oih", "oijee", "oijeh", "oo", "ooh", "oo-oh", "oo-ohh", "oot", "ossa", "ot", "paa", "pah",
    "pahh", "pakaa", "pamm", "pantsti", "pardon", "pardonks", "parlartsti", "parts", "partsti",
    "partsumdi", "partsumm", "pastoi", "pats", "patst", "patsti", "pau", "pauh", "pauhti", "pele",
    "pfui", "phuh", "phuuh", "phäh", "phähh", "piiks", "piip", "piiri-pääri", "pimm", "pimm-pamm",
    "pimm-pomm", "pimm-põmm", "piraki", "piuks", "piu-pau", "plaks", "plaksti", "plarts",
    "plartsti", "plats", "platsti", "plauh", "plauhh", "plauhti", "pliks", "pliks-plaks", "plinn",
    "pliraki", "plirts", "plirtsti", "pliu", "pliuh", "ploks", "plotsti", "plumps", "plumpsti",
    "plõks", "plõksti", "plõmdi", "plõmm", "plõnn", "plärr", "plärts", "plärtsat", "plärtsti",
    "pläu", "pläuh", "plää", "plörtsat", "pomm", "popp", "pops", "popsti", "ports", "pot", "pots",
    "potsti", "pott", "praks", "praksti", "prants", "prantsaki", "prantsti", "prassai", "prauh",
    "prauhh", "prauhti", "priks", "priuh", "priuhh", "priuh-prauh", "proosit", "proost", "prr",
    "prrr", "prõks", "prõksti", "prõmdi", "prõmm", "prõntsti", "prääk", "prääks", "pst", "psst",
    "ptrr", "ptruu", "ptüi", "puh", "puhh", "puksti", "pumm", "pumps", "pup-pup-pup", "purts",
    "puuh", "põks", "põksti", "põmdi", "põmm", "põmmadi", "põnks", "põnn", "põnnadi", "põnt",
    "põnts", "põntsti", "põraki", "põrr", "põrra-põrra", "päh", "pähh", "päntsti", "pää", "pöörd",
    "püh", "raks", "raksti", "raps", "rapsti", "ratataa", "rauh", "riips", "riipsti", "riks",
    "riks-raks", "rips-raps", "rivitult", "robaki", "rops", "ropsaki", "ropsti", "ruik", "räntsti",
    "räts", "röh", "röhh", "sah", "sahh", "sahkat", "saps", "sapsti", "sauh", "sauhti", "servus",
    "sihkadi-sahkadi", "sihka-sahka", "sihkat-sahkat", "silks", "silk-solk", "sips", "sipsti",
    "sirr", "sirr-sorr", "sirts", "sirtsti", "siu", "siuh", "siuh-sauh", "siuh-säuh", "siuhti",
    "siuks", "siuts", "skool", "so", "soh", "solks", "solksti", "solpsti", "soo", "sooh", "so-oh",
    "soo-oh", "sopp", "sops", "sopsti", "sorr", "sorts", "sortsti", "so-soo", "soss", "soss-soss",
    "ss", "sss", "sst", "stopp", "suhkat-sahkat", "sulk", "sulks", "sulksti", "sull", "sulla-sulla",
    "sulpa-sulpa", "sulps", "sulpsti", "sumaki", "sumdi", "summ", "summat-summat", "sups",
    "supsaku", "supsti", "surts", "surtsti", "suss", "susti", "suts", "sutsti", "säh", "sähke",
    "särts", "särtsti", "säu", "säuh", "säuhti", "taevake", "taevakene", "takk", "tere", "terekest",
    "tibi-tibi", "tikk-takk", "tiks", "tilk", "tilks", "till", "tilla-talla", "till-tall",
    "tilulii", "tinn", "tip", "tip-tap", "tirr", "tirtsti", "tiu", "tjaa", "tjah", "tohhoh",
    "tohhoo", "tohoh", "tohoo", "tok", "tokk", "toks", "toksti", "tonks", "tonksti", "tota",
    "totsti", "tot-tot", "tprr", "tpruu", "trah", "trahh", "trallallaa", "trill", "trillallaa",
    "trr", "trrr", "tsah", "tsahh", "tsilk", "tsilk-tsolk", "tsirr", "tsiuh", "tskae", "tsolk",
    "tss", "tst", "tsst", "tsuhh", "tsuk", "tsumm", "tsurr", "tsäuh", "tšao", "tšš", "tššš", "tuk",
    "tuks", "turts", "turtsti", "tutki", "tutkit", "tutu-lutu", "tutulutu", "tuut", "tuutu-luutu",
    "tõks", "tötsti", "tümps", "uh", "uhh", "uh-huu", "uhtsa", "uhtsaa", "uhuh", "uhuu", "ui",
    "uih", "uih-aih", "uijah", "uijeh", "uist", "uit", "uka", "upsti", "uraa", "urjah", "urjeh",
    "urjoh", "urjuh", "urr", "urraa", "ust", "utu", "uu", "uuh", "vaak", "vaat", "vae", "vaeh",
    "vai", "vat", "vau", "vhüüt", "vidiit", "viiks", "vilks", "vilksti", "vinki-vinki", "virdi",
    "virr", "viu", "viudi", "viuh", "viuhti", "voeh", "voh", "vohh", "volks", "volksti", "vooh",
    "vops", "vopsti", "vot", "vuh", "vuhti", "vuih", "vulks", "vulksti", "vull", "vulpsti", "vups",
    "vupsaki", "vupsaku", "vupsti", "vurdi", "vurr", "vurra-vurra", "vurts", "vurtsti", "vutt",
    "võe", "võeh", "või", "võih", "võrr", "võts", "võtt", "vääks", "õe", "õits", "õk", "õkk", "õrr",
    "õss", "õuh", "äh", "ähh", "ähhähhää", "äh-hää", "äh-äh-hää", "äiu", "äiu-ää", "äss", "ää",
    "ääh", "äähh", "öh", "öhh", "ök", "üh", "eelmine", "eikeegi", "eimiski", "emb-kumb", "enam",
    "enim", "iga", "igasugune", "igaüks", "ise", "isesugune", "järgmine", "keegi", "kes", "kumb",
    "kumbki", "kõik", "meiesugune", "meietaoline", "midagi", "mihuke", "mihukene", "milletaoline",
    "milline", "mina", "minake", "mingi", "mingisugune", "minusugune", "minutaoline", "mis",
    "miski", "miskisugune", "missugune", "misuke", "mitmes", "mitmesugune", "mitu", "mitu-mitu",
    "mitu-setu", "muu", "mõlema", "mõnesugune", "mõni", "mõningane", "mõningas", "mäherdune",
    "määrane", "naasugune", "need", "nemad", "nendesugune", "nendetaoline", "nihuke", "nihukene",
    "niimitu", "niisamasugune", "niisugune", "nisuke", "nisukene", "oma", "omaenese", "omasugune",
    "omataoline", "pool", "praegune", "sama", "samasugune", "samataoline", "see", "seesama",
    "seesamane", "seesamune", "seesinane", "seesugune", "selline", "sihuke", "sihukene", "sina",
    "sinusugune", "sinutaoline", "siuke", "siukene", "säherdune", "säärane", "taoline",
    "teiesugune", "teine", "teistsugune", "tema", "temake", "temakene", "temasugune", "temataoline",
    "too", "toosama", "toosamane", "üks", "üksteise", "hakkama", "minema", "olema", "pidama",
    "saama", "tegema", "tulema", "võima",
)

internal class EstonianSnowballStemmer : SnowballProgram() {
    private var iP1 = 0

    private fun markRegions(): Boolean {
        iP1 = limit
        golab0@ while (true) {
            var v_1 = cursor
            lab1@ do {
                if (!(inGrouping(G_V1, 97, 252))) {
                    break@lab1
                }
                cursor = v_1
                break@golab0
            } while (false)
            cursor = v_1
            if (cursor >= limit) {
                return false
            }
            cursor++
        }
        golab2@ while (true) {
            lab3@ do {
                if (!(outGrouping(G_V1, 97, 252))) {
                    break@lab3
                }
                break@golab2
            } while (false)
            if (cursor >= limit) {
                return false
            }
            cursor++
        }
        iP1 = cursor
        return true
    }

    private fun emphasis(): Boolean {
        var among_var = 0
        if (cursor < iP1) {
            return false
        }
        var v_2 = limitBackward
        limitBackward = iP1
        ket = cursor
        among_var = findAmongB(A_0)
        if (among_var == 0) {
            limitBackward = v_2
            return false
        }
        bra = cursor
        limitBackward = v_2
        var v_3 = limit - cursor
        if (true) {
            var c = cursor - 4
            if (c < limitBackward) {
                return false
            }
            cursor = c
        }
        cursor = limit - v_3
        when (among_var) {
            1 -> {
                var v_4 = limit - cursor
                if (!(inGroupingB(G_GI, 97, 252))) {
                    return false
                }
                cursor = limit - v_4
                if (true) {
                    var v_5 = limit - cursor
                    lab0@ do {
                        if (!LONGV()) {
                            break@lab0
                        }
                        return false
                    } while (false)
                    cursor = limit - v_5
                }
                sliceDel()
            }
            2 -> {
                if (!(inGroupingB(G_KI, 98, 382))) {
                    return false
                }
                sliceDel()
            }
        }
        return true
    }

    private fun verb(): Boolean {
        var among_var = 0
        if (cursor < iP1) {
            return false
        }
        var v_2 = limitBackward
        limitBackward = iP1
        ket = cursor
        among_var = findAmongB(A_1)
        if (among_var == 0) {
            limitBackward = v_2
            return false
        }
        bra = cursor
        limitBackward = v_2
        when (among_var) {
            1 -> sliceDel()
            2 -> sliceFrom("a")
            3 -> {
                if (!(inGroupingB(G_V1, 97, 252))) {
                    return false
                }
                sliceDel()
            }
        }
        return true
    }

    private fun LONGV(): Boolean {
        if (findAmongB(A_2) == 0) {
            return false
        }
        return true
    }

    private fun iPlural(): Boolean {
        if (cursor < iP1) {
            return false
        }
        var v_2 = limitBackward
        limitBackward = iP1
        ket = cursor
        if (findAmongB(A_3) == 0) {
            limitBackward = v_2
            return false
        }
        bra = cursor
        limitBackward = v_2
        if (!(inGroupingB(G_RV, 97, 117))) {
            return false
        }
        sliceDel()
        return true
    }

    private fun specialNounEndings(): Boolean {
        var among_var = 0
        if (cursor < iP1) {
            return false
        }
        var v_2 = limitBackward
        limitBackward = iP1
        ket = cursor
        among_var = findAmongB(A_4)
        if (among_var == 0) {
            limitBackward = v_2
            return false
        }
        bra = cursor
        limitBackward = v_2
        when (among_var) {
            1 -> sliceFrom("lase")
            2 -> sliceFrom("mise")
            3 -> sliceFrom("lise")
        }
        return true
    }

    private fun caseEnding(): Boolean {
        var among_var = 0
        if (cursor < iP1) {
            return false
        }
        var v_2 = limitBackward
        limitBackward = iP1
        ket = cursor
        among_var = findAmongB(A_5)
        if (among_var == 0) {
            limitBackward = v_2
            return false
        }
        bra = cursor
        limitBackward = v_2
        when (among_var) {
            1 -> {
                lab0@ do {
                    var v_3 = limit - cursor
                    lab1@ do {
                        if (!(inGroupingB(G_RV, 97, 117))) {
                            break@lab1
                        }
                        break@lab0
                    } while (false)
                    cursor = limit - v_3
                    if (!LONGV()) {
                        return false
                    }
                } while (false)
            }
            2 -> {
                var v_4 = limit - cursor
                if (true) {
                    var c = cursor - 4
                    if (c < limitBackward) {
                        return false
                    }
                    cursor = c
                }
                cursor = limit - v_4
            }
        }
        sliceDel()
        return true
    }

    private fun pluralThreeFirstCases(): Boolean {
        var among_var = 0
        if (cursor < iP1) {
            return false
        }
        var v_2 = limitBackward
        limitBackward = iP1
        ket = cursor
        among_var = findAmongB(A_7)
        if (among_var == 0) {
            limitBackward = v_2
            return false
        }
        bra = cursor
        limitBackward = v_2
        when (among_var) {
            1 -> sliceFrom("iku")
            2 -> {
                if (true) {
                    var v_3 = limit - cursor
                    lab0@ do {
                        if (!LONGV()) {
                            break@lab0
                        }
                        return false
                    } while (false)
                    cursor = limit - v_3
                }
                sliceDel()
            }
            3 -> {
                lab1@ do {
                    var v_4 = limit - cursor
                    lab2@ do {
                        var v_5 = limit - cursor
                        if (true) {
                            var c = cursor - 4
                            if (c < limitBackward) {
                                break@lab2
                            }
                            cursor = c
                        }
                        cursor = limit - v_5
                        among_var = findAmongB(A_6)
                        when (among_var) {
                            1 -> sliceFrom("e")
                            2 -> sliceDel()
                        }
                        break@lab1
                    } while (false)
                    cursor = limit - v_4
                    sliceFrom("t")
                } while (false)
            }
            4 -> {
                lab3@ do {
                    var v_6 = limit - cursor
                    lab4@ do {
                        if (!(inGroupingB(G_RV, 97, 117))) {
                            break@lab4
                        }
                        break@lab3
                    } while (false)
                    cursor = limit - v_6
                    if (!LONGV()) {
                        return false
                    }
                } while (false)
                sliceDel()
            }
        }
        return true
    }

    private fun nu(): Boolean {
        if (cursor < iP1) {
            return false
        }
        var v_2 = limitBackward
        limitBackward = iP1
        ket = cursor
        if (findAmongB(A_8) == 0) {
            limitBackward = v_2
            return false
        }
        bra = cursor
        limitBackward = v_2
        sliceDel()
        return true
    }

    private fun undoubleKpt(): Boolean {
        var among_var = 0
        if (!(inGroupingB(G_V1, 97, 252))) {
            return false
        }
        if (iP1 > cursor) {
            return false
        }
        ket = cursor
        among_var = findAmongB(A_9)
        if (among_var == 0) {
            return false
        }
        bra = cursor
        when (among_var) {
            1 -> sliceFrom("k")
            2 -> sliceFrom("p")
            3 -> sliceFrom("t")
        }
        return true
    }

    private fun degrees(): Boolean {
        var among_var = 0
        if (cursor < iP1) {
            return false
        }
        var v_2 = limitBackward
        limitBackward = iP1
        ket = cursor
        among_var = findAmongB(A_10)
        if (among_var == 0) {
            limitBackward = v_2
            return false
        }
        bra = cursor
        limitBackward = v_2
        when (among_var) {
            1 -> {
                if (!(inGroupingB(G_RV, 97, 117))) {
                    return false
                }
                sliceDel()
            }
            2 -> sliceDel()
        }
        return true
    }

    private fun substantive(): Boolean {
        var v_1 = limit - cursor
        specialNounEndings()
        cursor = limit - v_1
        var v_2 = limit - cursor
        caseEnding()
        cursor = limit - v_2
        var v_3 = limit - cursor
        pluralThreeFirstCases()
        cursor = limit - v_3
        var v_4 = limit - cursor
        degrees()
        cursor = limit - v_4
        var v_5 = limit - cursor
        iPlural()
        cursor = limit - v_5
        var v_6 = limit - cursor
        nu()
        cursor = limit - v_6
        return true
    }

    private fun verbExceptions(): Boolean {
        var among_var = 0
        bra = cursor
        among_var = findAmong(A_11)
        if (among_var == 0) {
            return false
        }
        ket = cursor
        if (cursor < limit) {
            return false
        }
        when (among_var) {
            1 -> sliceFrom("joo")
            2 -> sliceFrom("saa")
            3 -> sliceFrom("viima")
            4 -> sliceFrom("keesi")
            5 -> sliceFrom("l\u00F6\u00F6")
            6 -> sliceFrom("l\u00F5i")
            7 -> sliceFrom("loo")
            8 -> sliceFrom("k\u00E4isi")
            9 -> sliceFrom("s\u00F6\u00F6")
            10 -> sliceFrom("too")
            11 -> sliceFrom("v\u00F5isi")
            12 -> sliceFrom("j\u00E4\u00E4ma")
            13 -> sliceFrom("m\u00FC\u00FCsi")
            14 -> sliceFrom("luge")
            15 -> sliceFrom("p\u00F5de")
            16 -> sliceFrom("ladu")
            17 -> sliceFrom("tegi")
            18 -> sliceFrom("n\u00E4gi")
        }
        return true
    }

    override fun stem(): Boolean {
        if (true) {
            var v_1 = cursor
            lab0@ do {
                if (!verbExceptions()) {
                    break@lab0
                }
                return false
            } while (false)
            cursor = v_1
        }
        var v_2 = cursor
        markRegions()
        cursor = v_2
        limitBackward = cursor
        cursor = limit
        var v_3 = limit - cursor
        emphasis()
        cursor = limit - v_3
        var v_4 = limit - cursor
        lab1@ do {
            lab2@ do {
                var v_5 = limit - cursor
                lab3@ do {
                    if (!verb()) {
                        break@lab3
                    }
                    break@lab2
                } while (false)
                cursor = limit - v_5
                substantive()
            } while (false)
        } while (false)
        cursor = limit - v_4
        var v_6 = limit - cursor
        undoubleKpt()
        cursor = limit - v_6
        cursor = limitBackward
        return true
    }

    private companion object {
        val A_0 = arrayOf(
            Among("gi", -1, 1),
            Among("ki", -1, 2),
        )

        val A_1 = arrayOf(
            Among("da", -1, 3),
            Among("mata", -1, 1),
            Among("b", -1, 3),
            Among("ksid", -1, 1),
            Among("nuksid", 3, 1),
            Among("me", -1, 3),
            Among("sime", 5, 1),
            Among("ksime", 6, 1),
            Among("nuksime", 7, 1),
            Among("akse", -1, 2),
            Among("dakse", 9, 1),
            Among("takse", 9, 1),
            Among("site", -1, 1),
            Among("ksite", 12, 1),
            Among("nuksite", 13, 1),
            Among("n", -1, 3),
            Among("sin", 15, 1),
            Among("ksin", 16, 1),
            Among("nuksin", 17, 1),
            Among("daks", -1, 1),
            Among("taks", -1, 1),
        )

        val A_2 = arrayOf(
            Among("aa", -1, -1),
            Among("ee", -1, -1),
            Among("ii", -1, -1),
            Among("oo", -1, -1),
            Among("uu", -1, -1),
            Among("\u00E4\u00E4", -1, -1),
            Among("\u00F5\u00F5", -1, -1),
            Among("\u00F6\u00F6", -1, -1),
            Among("\u00FC\u00FC", -1, -1),
        )

        val A_3 = arrayOf(
            Among("i", -1, 1),
        )

        val A_4 = arrayOf(
            Among("lane", -1, 1),
            Among("line", -1, 3),
            Among("mine", -1, 2),
            Among("lasse", -1, 1),
            Among("lisse", -1, 3),
            Among("misse", -1, 2),
            Among("lasi", -1, 1),
            Among("lisi", -1, 3),
            Among("misi", -1, 2),
            Among("last", -1, 1),
            Among("list", -1, 3),
            Among("mist", -1, 2),
        )

        val A_5 = arrayOf(
            Among("ga", -1, 1),
            Among("ta", -1, 1),
            Among("le", -1, 1),
            Among("sse", -1, 1),
            Among("l", -1, 1),
            Among("s", -1, 1),
            Among("ks", 5, 1),
            Among("t", -1, 2),
            Among("lt", 7, 1),
            Among("st", 7, 1),
        )

        val A_6 = arrayOf(
            Among("", -1, 2),
            Among("las", 0, 1),
            Among("lis", 0, 1),
            Among("mis", 0, 1),
            Among("t", 0, -1),
        )

        val A_7 = arrayOf(
            Among("d", -1, 4),
            Among("sid", 0, 2),
            Among("de", -1, 4),
            Among("ikkude", 2, 1),
            Among("ike", -1, 1),
            Among("ikke", -1, 1),
            Among("te", -1, 3),
        )

        val A_8 = arrayOf(
            Among("va", -1, -1),
            Among("du", -1, -1),
            Among("nu", -1, -1),
            Among("tu", -1, -1),
        )

        val A_9 = arrayOf(
            Among("kk", -1, 1),
            Among("pp", -1, 2),
            Among("tt", -1, 3),
        )

        val A_10 = arrayOf(
            Among("ma", -1, 2),
            Among("mai", -1, 1),
            Among("m", -1, 1),
        )

        val A_11 = arrayOf(
            Among("joob", -1, 1),
            Among("jood", -1, 1),
            Among("joodakse", 1, 1),
            Among("jooma", -1, 1),
            Among("joomata", 3, 1),
            Among("joome", -1, 1),
            Among("joon", -1, 1),
            Among("joote", -1, 1),
            Among("joovad", -1, 1),
            Among("juua", -1, 1),
            Among("juuakse", 9, 1),
            Among("j\u00E4i", -1, 12),
            Among("j\u00E4id", 11, 12),
            Among("j\u00E4ime", 11, 12),
            Among("j\u00E4in", 11, 12),
            Among("j\u00E4ite", 11, 12),
            Among("j\u00E4\u00E4b", -1, 12),
            Among("j\u00E4\u00E4d", -1, 12),
            Among("j\u00E4\u00E4da", 17, 12),
            Among("j\u00E4\u00E4dakse", 18, 12),
            Among("j\u00E4\u00E4di", 17, 12),
            Among("j\u00E4\u00E4ks", -1, 12),
            Among("j\u00E4\u00E4ksid", 21, 12),
            Among("j\u00E4\u00E4ksime", 21, 12),
            Among("j\u00E4\u00E4ksin", 21, 12),
            Among("j\u00E4\u00E4ksite", 21, 12),
            Among("j\u00E4\u00E4ma", -1, 12),
            Among("j\u00E4\u00E4mata", 26, 12),
            Among("j\u00E4\u00E4me", -1, 12),
            Among("j\u00E4\u00E4n", -1, 12),
            Among("j\u00E4\u00E4te", -1, 12),
            Among("j\u00E4\u00E4vad", -1, 12),
            Among("j\u00F5i", -1, 1),
            Among("j\u00F5id", 32, 1),
            Among("j\u00F5ime", 32, 1),
            Among("j\u00F5in", 32, 1),
            Among("j\u00F5ite", 32, 1),
            Among("keeb", -1, 4),
            Among("keed", -1, 4),
            Among("keedakse", 38, 4),
            Among("keeks", -1, 4),
            Among("keeksid", 40, 4),
            Among("keeksime", 40, 4),
            Among("keeksin", 40, 4),
            Among("keeksite", 40, 4),
            Among("keema", -1, 4),
            Among("keemata", 45, 4),
            Among("keeme", -1, 4),
            Among("keen", -1, 4),
            Among("kees", -1, 4),
            Among("keeta", -1, 4),
            Among("keete", -1, 4),
            Among("keevad", -1, 4),
            Among("k\u00E4ia", -1, 8),
            Among("k\u00E4iakse", 53, 8),
            Among("k\u00E4ib", -1, 8),
            Among("k\u00E4id", -1, 8),
            Among("k\u00E4idi", 56, 8),
            Among("k\u00E4iks", -1, 8),
            Among("k\u00E4iksid", 58, 8),
            Among("k\u00E4iksime", 58, 8),
            Among("k\u00E4iksin", 58, 8),
            Among("k\u00E4iksite", 58, 8),
            Among("k\u00E4ima", -1, 8),
            Among("k\u00E4imata", 63, 8),
            Among("k\u00E4ime", -1, 8),
            Among("k\u00E4in", -1, 8),
            Among("k\u00E4is", -1, 8),
            Among("k\u00E4ite", -1, 8),
            Among("k\u00E4ivad", -1, 8),
            Among("laob", -1, 16),
            Among("laod", -1, 16),
            Among("laoks", -1, 16),
            Among("laoksid", 72, 16),
            Among("laoksime", 72, 16),
            Among("laoksin", 72, 16),
            Among("laoksite", 72, 16),
            Among("laome", -1, 16),
            Among("laon", -1, 16),
            Among("laote", -1, 16),
            Among("laovad", -1, 16),
            Among("loeb", -1, 14),
            Among("loed", -1, 14),
            Among("loeks", -1, 14),
            Among("loeksid", 83, 14),
            Among("loeksime", 83, 14),
            Among("loeksin", 83, 14),
            Among("loeksite", 83, 14),
            Among("loeme", -1, 14),
            Among("loen", -1, 14),
            Among("loete", -1, 14),
            Among("loevad", -1, 14),
            Among("loob", -1, 7),
            Among("lood", -1, 7),
            Among("loodi", 93, 7),
            Among("looks", -1, 7),
            Among("looksid", 95, 7),
            Among("looksime", 95, 7),
            Among("looksin", 95, 7),
            Among("looksite", 95, 7),
            Among("looma", -1, 7),
            Among("loomata", 100, 7),
            Among("loome", -1, 7),
            Among("loon", -1, 7),
            Among("loote", -1, 7),
            Among("loovad", -1, 7),
            Among("luua", -1, 7),
            Among("luuakse", 106, 7),
            Among("l\u00F5i", -1, 6),
            Among("l\u00F5id", 108, 6),
            Among("l\u00F5ime", 108, 6),
            Among("l\u00F5in", 108, 6),
            Among("l\u00F5ite", 108, 6),
            Among("l\u00F6\u00F6b", -1, 5),
            Among("l\u00F6\u00F6d", -1, 5),
            Among("l\u00F6\u00F6dakse", 114, 5),
            Among("l\u00F6\u00F6di", 114, 5),
            Among("l\u00F6\u00F6ks", -1, 5),
            Among("l\u00F6\u00F6ksid", 117, 5),
            Among("l\u00F6\u00F6ksime", 117, 5),
            Among("l\u00F6\u00F6ksin", 117, 5),
            Among("l\u00F6\u00F6ksite", 117, 5),
            Among("l\u00F6\u00F6ma", -1, 5),
            Among("l\u00F6\u00F6mata", 122, 5),
            Among("l\u00F6\u00F6me", -1, 5),
            Among("l\u00F6\u00F6n", -1, 5),
            Among("l\u00F6\u00F6te", -1, 5),
            Among("l\u00F6\u00F6vad", -1, 5),
            Among("l\u00FC\u00FCa", -1, 5),
            Among("l\u00FC\u00FCakse", 128, 5),
            Among("m\u00FC\u00FCa", -1, 13),
            Among("m\u00FC\u00FCakse", 130, 13),
            Among("m\u00FC\u00FCb", -1, 13),
            Among("m\u00FC\u00FCd", -1, 13),
            Among("m\u00FC\u00FCdi", 133, 13),
            Among("m\u00FC\u00FCks", -1, 13),
            Among("m\u00FC\u00FCksid", 135, 13),
            Among("m\u00FC\u00FCksime", 135, 13),
            Among("m\u00FC\u00FCksin", 135, 13),
            Among("m\u00FC\u00FCksite", 135, 13),
            Among("m\u00FC\u00FCma", -1, 13),
            Among("m\u00FC\u00FCmata", 140, 13),
            Among("m\u00FC\u00FCme", -1, 13),
            Among("m\u00FC\u00FCn", -1, 13),
            Among("m\u00FC\u00FCs", -1, 13),
            Among("m\u00FC\u00FCte", -1, 13),
            Among("m\u00FC\u00FCvad", -1, 13),
            Among("n\u00E4eb", -1, 18),
            Among("n\u00E4ed", -1, 18),
            Among("n\u00E4eks", -1, 18),
            Among("n\u00E4eksid", 149, 18),
            Among("n\u00E4eksime", 149, 18),
            Among("n\u00E4eksin", 149, 18),
            Among("n\u00E4eksite", 149, 18),
            Among("n\u00E4eme", -1, 18),
            Among("n\u00E4en", -1, 18),
            Among("n\u00E4ete", -1, 18),
            Among("n\u00E4evad", -1, 18),
            Among("n\u00E4gema", -1, 18),
            Among("n\u00E4gemata", 158, 18),
            Among("n\u00E4ha", -1, 18),
            Among("n\u00E4hakse", 160, 18),
            Among("n\u00E4hti", -1, 18),
            Among("p\u00F5eb", -1, 15),
            Among("p\u00F5ed", -1, 15),
            Among("p\u00F5eks", -1, 15),
            Among("p\u00F5eksid", 165, 15),
            Among("p\u00F5eksime", 165, 15),
            Among("p\u00F5eksin", 165, 15),
            Among("p\u00F5eksite", 165, 15),
            Among("p\u00F5eme", -1, 15),
            Among("p\u00F5en", -1, 15),
            Among("p\u00F5ete", -1, 15),
            Among("p\u00F5evad", -1, 15),
            Among("saab", -1, 2),
            Among("saad", -1, 2),
            Among("saada", 175, 2),
            Among("saadakse", 176, 2),
            Among("saadi", 175, 2),
            Among("saaks", -1, 2),
            Among("saaksid", 179, 2),
            Among("saaksime", 179, 2),
            Among("saaksin", 179, 2),
            Among("saaksite", 179, 2),
            Among("saama", -1, 2),
            Among("saamata", 184, 2),
            Among("saame", -1, 2),
            Among("saan", -1, 2),
            Among("saate", -1, 2),
            Among("saavad", -1, 2),
            Among("sai", -1, 2),
            Among("said", 190, 2),
            Among("saime", 190, 2),
            Among("sain", 190, 2),
            Among("saite", 190, 2),
            Among("s\u00F5i", -1, 9),
            Among("s\u00F5id", 195, 9),
            Among("s\u00F5ime", 195, 9),
            Among("s\u00F5in", 195, 9),
            Among("s\u00F5ite", 195, 9),
            Among("s\u00F6\u00F6b", -1, 9),
            Among("s\u00F6\u00F6d", -1, 9),
            Among("s\u00F6\u00F6dakse", 201, 9),
            Among("s\u00F6\u00F6di", 201, 9),
            Among("s\u00F6\u00F6ks", -1, 9),
            Among("s\u00F6\u00F6ksid", 204, 9),
            Among("s\u00F6\u00F6ksime", 204, 9),
            Among("s\u00F6\u00F6ksin", 204, 9),
            Among("s\u00F6\u00F6ksite", 204, 9),
            Among("s\u00F6\u00F6ma", -1, 9),
            Among("s\u00F6\u00F6mata", 209, 9),
            Among("s\u00F6\u00F6me", -1, 9),
            Among("s\u00F6\u00F6n", -1, 9),
            Among("s\u00F6\u00F6te", -1, 9),
            Among("s\u00F6\u00F6vad", -1, 9),
            Among("s\u00FC\u00FCa", -1, 9),
            Among("s\u00FC\u00FCakse", 215, 9),
            Among("teeb", -1, 17),
            Among("teed", -1, 17),
            Among("teeks", -1, 17),
            Among("teeksid", 219, 17),
            Among("teeksime", 219, 17),
            Among("teeksin", 219, 17),
            Among("teeksite", 219, 17),
            Among("teeme", -1, 17),
            Among("teen", -1, 17),
            Among("teete", -1, 17),
            Among("teevad", -1, 17),
            Among("tegema", -1, 17),
            Among("tegemata", 228, 17),
            Among("teha", -1, 17),
            Among("tehakse", 230, 17),
            Among("tehti", -1, 17),
            Among("toob", -1, 10),
            Among("tood", -1, 10),
            Among("toodi", 234, 10),
            Among("tooks", -1, 10),
            Among("tooksid", 236, 10),
            Among("tooksime", 236, 10),
            Among("tooksin", 236, 10),
            Among("tooksite", 236, 10),
            Among("tooma", -1, 10),
            Among("toomata", 241, 10),
            Among("toome", -1, 10),
            Among("toon", -1, 10),
            Among("toote", -1, 10),
            Among("toovad", -1, 10),
            Among("tuua", -1, 10),
            Among("tuuakse", 247, 10),
            Among("t\u00F5i", -1, 10),
            Among("t\u00F5id", 249, 10),
            Among("t\u00F5ime", 249, 10),
            Among("t\u00F5in", 249, 10),
            Among("t\u00F5ite", 249, 10),
            Among("viia", -1, 3),
            Among("viiakse", 254, 3),
            Among("viib", -1, 3),
            Among("viid", -1, 3),
            Among("viidi", 257, 3),
            Among("viiks", -1, 3),
            Among("viiksid", 259, 3),
            Among("viiksime", 259, 3),
            Among("viiksin", 259, 3),
            Among("viiksite", 259, 3),
            Among("viima", -1, 3),
            Among("viimata", 264, 3),
            Among("viime", -1, 3),
            Among("viin", -1, 3),
            Among("viisime", -1, 3),
            Among("viisin", -1, 3),
            Among("viisite", -1, 3),
            Among("viite", -1, 3),
            Among("viivad", -1, 3),
            Among("v\u00F5ib", -1, 11),
            Among("v\u00F5id", -1, 11),
            Among("v\u00F5ida", 274, 11),
            Among("v\u00F5idakse", 275, 11),
            Among("v\u00F5idi", 274, 11),
            Among("v\u00F5iks", -1, 11),
            Among("v\u00F5iksid", 278, 11),
            Among("v\u00F5iksime", 278, 11),
            Among("v\u00F5iksin", 278, 11),
            Among("v\u00F5iksite", 278, 11),
            Among("v\u00F5ima", -1, 11),
            Among("v\u00F5imata", 283, 11),
            Among("v\u00F5ime", -1, 11),
            Among("v\u00F5in", -1, 11),
            Among("v\u00F5is", -1, 11),
            Among("v\u00F5ite", -1, 11),
            Among("v\u00F5ivad", -1, 11),
        )

        val G_V1 = charArrayOf(17.toChar(), 65.toChar(), 16.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 8.toChar(), 0.toChar(), 48.toChar(), 8.toChar())

        val G_RV = charArrayOf(17.toChar(), 65.toChar(), 16.toChar())

        val G_KI = charArrayOf(117.toChar(), 66.toChar(), 6.toChar(), 1.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 128.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 16.toChar())

        val G_GI = charArrayOf(21.toChar(), 123.toChar(), 243.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 8.toChar(), 0.toChar(), 48.toChar(), 8.toChar())
    }
}

/**
 * Snowball stemmer filter for Estonian matching Apache Lucene's
 * `SnowballFilter(EstonianStemmer)`.
 */
public class EstonianStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    private val stemmer = EstonianSnowballStemmer()

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemmer.stemWord(token.term))
    }
}

/**
 * Estonian [Analyzer]: [Uax29StandardTokenizer] -> [LowerCaseFilter] -> [StopFilter] ->
 * [EstonianStemFilter], matching Apache Lucene's `EstonianAnalyzer`.
 */
public class EstonianAnalyzer(
    private val stopWords: Set<String> = EstonianStopWords,
    private val stemExclusions: Set<String> = emptySet(),
) : Analyzer {
    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        LowerCaseFilter,
        StopFilter(stopWords),
        EstonianStemFilter(stemExclusions),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default stopword set for [EstonianAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = EstonianStopWords
    }
}
