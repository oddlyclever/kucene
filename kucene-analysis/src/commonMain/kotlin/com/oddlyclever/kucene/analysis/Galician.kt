package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default Galician stop words matching Apache Lucene's `GalicianAnalyzer.getDefaultStopSet()`.
 */
public val GalicianStopWords: Set<String> = setOf(
    "# galican stopwords", "a", "aínda", "alí", "aquel", "aquela", "aquelas", "aqueles", "aquilo",
    "aquí", "ao", "aos", "as", "así", "á", "ben", "cando", "che", "co", "coa", "comigo", "con",
    "connosco", "contigo", "convosco", "coas", "cos", "cun", "cuns", "cunha", "cunhas", "da",
    "dalgunha", "dalgunhas", "dalgún", "dalgúns", "das", "de", "del", "dela", "delas", "deles",
    "desde", "deste", "do", "dos", "dun", "duns", "dunha", "dunhas", "e", "el", "ela", "elas",
    "eles", "en", "era", "eran", "esa", "esas", "ese", "eses", "esta", "estar", "estaba", "está",
    "están", "este", "estes", "estiven", "estou", "eu", "é", "facer", "foi", "foron", "fun",
    "había", "hai", "iso", "isto", "la", "las", "lle", "lles", "lo", "los", "mais", "me", "meu",
    "meus", "min", "miña", "miñas", "moi", "na", "nas", "neste", "nin", "no", "non", "nos", "nosa",
    "nosas", "noso", "nosos", "nós", "nun", "nunha", "nuns", "nunhas", "o", "os", "ou", "ó", "ós",
    "para", "pero", "pode", "pois", "pola", "polas", "polo", "polos", "por", "que", "se", "senón",
    "ser", "seu", "seus", "sexa", "sido", "sobre", "súa", "súas", "tamén", "tan", "te", "ten",
    "teñen", "teño", "ter", "teu", "teus", "ti", "tido", "tiña", "tiven", "túa", "túas", "un",
    "unha", "unhas", "uns", "vos", "vosa", "vosas", "voso", "vosos", "vós",
)
private val STEP_PLURAL: RslpStep = RslpStep(
    rules = arrayOf(
        RslpRuleWithSetExceptions("ns", 1, "n", setOf("luns", "furatapóns", "furatapons")),
        RslpRule("ós", 3, "ón"),
        RslpRule("ões", 3, "ón"),
        RslpRuleWithSetExceptions("ães", 1, "ão", setOf("mães", "magalhães")),
        RslpRuleWithSetExceptions("ais", 2, "al", setOf("cais", "tais", "mais", "pais", "ademais")),
        RslpRuleWithSetExceptions("áis", 2, "al", setOf("cáis", "táis", "máis", "páis", "ademáis")),
        RslpRule("éis", 2, "el"),
        RslpRule("eis", 2, "el"),
        RslpRuleWithSetExceptions("óis", 2, "ol", setOf("escornabóis")),
        RslpRuleWithSetExceptions("ois", 2, "ol", setOf("escornabois")),
        RslpRuleWithSetExceptions("ís", 2, "il", setOf("país")),
        RslpRuleWithSetExceptions("is", 2, "il", setOf("menfis", "pais", "kinguis")),
        RslpRuleWithSetExceptions("les", 2, "l", setOf("ingles", "marselles", "montreales", "senegales", "manizales", "móstoles", "nápoles")),
        RslpRuleWithSetExceptions("res", 3, "r", setOf("petres", "henares", "cáceres", "baleares", "linares", "londres", "mieres", "miraflores", "mércores", "venres", "pires")),
        RslpRule("ces", 2, "z"),
        RslpRule("zes", 2, "z"),
        RslpRule("ises", 3, "z"),
        RslpRuleWithSetExceptions("ás", 1, "al", setOf("más")),
        RslpRule("ses", 2, "s"),
        RslpRuleWithSetExceptions("s", 2, "", setOf("barbadés", "barcelonés", "cantonés", "gabonés", "llanés", "medinés", "escocés", "escocês", "francês", "barcelonês", "cantonês", "macramés", "reves", "barcelones", "cantones", "gabones", "llanes", "magallanes", "medines", "escoces", "frances", "xoves", "martes", "aliás", "pires", "lápis", "cais", "mais", "mas", "menos", "férias", "pêsames", "crúcis", "país", "cangas", "atenas", "asturias", "canarias", "filipinas", "honduras", "molucas", "caldas", "mascareñas", "micenas", "covarrubias", "psoas", "óculos", "nupcias", "xoves", "martes", "llanes")),
    ),
    minWordSize = 3,
    suffixes = arrayOf("s"),
)
private val STEP_UNIFICATION: RslpStep = RslpStep(
    rules = arrayOf(
        RslpRule("íssimo", 5, "ísimo"),
        RslpRule("íssima", 5, "ísima"),
        RslpRule("aço", 4, "azo"),
        RslpRule("aça", 4, "aza"),
        RslpRule("uça", 4, "uza"),
        RslpRule("lhar", 2, "llar"),
        RslpRule("lher", 2, "ller"),
        RslpRule("lhor", 2, "llor"),
        RslpRule("lho", 1, "llo"),
        RslpRule("nhar", 2, "ñar"),
        RslpRule("nhor", 2, "ñor"),
        RslpRule("nho", 1, "ño"),
        RslpRule("nha", 1, "ña"),
        RslpRule("ário", 3, "ario"),
        RslpRule("ária", 3, "aria"),
        RslpRule("able", 2, "ábel"),
        RslpRule("ável", 2, "ábel"),
        RslpRule("ible", 2, "íbel"),
        RslpRule("ível", 2, "íbel"),
        RslpRule("çom", 2, "ción"),
        RslpRule("agem", 2, "axe"),
        RslpRule("age", 2, "axe"),
        RslpRule("ão", 3, "ón"),
        RslpRule("ao", 1, "án"),
        RslpRule("au", 1, "án"),
        RslpRule("om", 3, "ón"),
        RslpRule("m", 2, "n"),
    ),
    minWordSize = 0,
    suffixes = null,
)
private val STEP_ADVERB: RslpStep = RslpStep(
    rules = arrayOf(
        RslpRuleWithSuffixExceptions("mente", 4, "", arrayOf("experimente", "vehemente", "sedimente")),
    ),
    minWordSize = 0,
    suffixes = null,
)
private val STEP_AUGMENTATIVE: RslpStep = RslpStep(
    rules = arrayOf(
        RslpRule("dísimo", 5, ""),
        RslpRule("dísima", 5, ""),
        RslpRule("bilísimo", 3, ""),
        RslpRule("bilísima", 3, ""),
        RslpRule("ísimo", 3, ""),
        RslpRule("ísima", 3, ""),
        RslpRule("ésimo", 3, ""),
        RslpRule("ésima", 3, ""),
        RslpRule("érrimo", 4, ""),
        RslpRule("érrima", 4, ""),
        RslpRuleWithSetExceptions("ana", 2, "", setOf("argana", "banana", "choupana", "espadana", "faciana", "iguana", "lantana", "macana", "membrana", "mesana", "nirvana", "obsidiana", "palangana", "pavana", "persiana", "pestana", "porcelana", "pseudomembrana", "roldana", "sábana", "salangana", "saragana", "ventana")),
        RslpRuleWithSetExceptions("án", 3, "", setOf("ademán", "bardán", "barregán", "corricán", "curricán", "faisán", "furacán", "fustán", "gabán", "gabián", "galán", "gañán", "lavacán", "mazán", "mourán", "rabadán", "serán", "serrán", "tabán", "titán", "tobogán", "verán", "volcán", "volován")),
        RslpRuleWithSetExceptions("azo", 4, "", setOf("abrazo", "espazo", "andazo", "bagazo", "balazo", "bandazo", "cachazo", "carazo", "denazo", "engazo", "famazo", "lampreazo", "pantocazo", "pedazo", "preñazo", "regazo", "ribazo", "sobrazo", "terrazo", "trompazo")),
        RslpRuleWithSetExceptions("aza", 3, "", setOf("alcarraza", "ameaza", "baraza", "broucaza", "burgaza", "cabaza", "cachaza", "calaza", "carpaza", "carraza", "coiraza", "colmaza", "fogaza", "famaza", "labaza", "liñaza", "melaza", "mordaza", "paraza", "pinaza", "rabaza", "rapaza", "trancaza")),
        RslpRuleWithSetExceptions("allo", 4, "", setOf("traballo")),
        RslpRule("alla", 4, ""),
        RslpRuleWithSetExceptions("arra", 3, "", setOf("cigarra", "cinzarra")),
        RslpRuleWithSetExceptions("astro", 3, "", setOf("balastro", "bimbastro", "canastro", "retropilastro")),
        RslpRuleWithSetExceptions("astra", 3, "", setOf("banastra", "canastra", "contrapilastra", "piastra", "pilastra")),
        RslpRuleWithSetExceptions("ázio", 3, "", setOf("topázio")),
        RslpRuleWithSetExceptions("elo", 4, "", setOf("bacelo", "barrelo", "bicarelo", "biquelo", "boquelo", "botelo", "bouquelo", "cacarelo", "cachelo", "cadrelo", "campelo", "candelo", "cantelo", "carabelo", "carambelo", "caramelo", "cercelo", "cerebelo", "chocarelo", "coitelo", "conchelo", "corbelo", "cotobelo", "couselo", "destelo", "desvelo", "esfácelo", "fandelo", "fardelo", "farelo", "farnelo", "flabelo", "ganchelo", "garfelo", "involucelo", "mantelo", "montelo", "outerelo", "padicelo", "pesadelo", "pinguelo", "piquelo", "rampelo", "rastrelo", "restelo", "tornecelo", "trabelo", "restrelo", "portelo", "ourelo", "zarapelo")),
        RslpRuleWithSetExceptions("eta", 3, "", setOf("arqueta", "atleta", "avoceta", "baioneta", "baldeta", "banqueta", "barraganeta", "barreta", "borleta", "buceta", "caceta", "calceta", "caldeta", "cambeta", "canaleta", "caneta", "carreta", "cerceta", "chaparreta", "chapeta", "chareta", "chincheta", "colcheta", "cometa", "corbeta", "corveta", "cuneta", "desteta", "espeta", "espoleta", "estafeta", "esteta", "faceta", "falanxeta", "frasqueta", "gaceta", "gabeta", "galleta", "garabeta", "gaveta", "glorieta", "lagareta", "lambeta", "lanceta", "libreta", "maceta", "macheta", "maleta", "malleta", "mareta", "marreta", "meseta", "mofeta", "muleta", "peseta", "planeta", "raqueta", "regreta", "saqueta", "veleta", "vendeta", "viñeta")),
        RslpRuleWithSetExceptions("ete", 3, "", setOf("alfinete", "ariete", "bacinete", "banquete", "barallete", "barrete", "billete", "binguelete", "birrete", "bonete", "bosquete", "bufete", "burlete", "cabalete", "cacahuete", "cavinete", "capacete", "carrete", "casarete", "casete", "chupete", "clarinete", "colchete", "colete", "capete", "curupete", "disquete", "estilete", "falsete", "ferrete", "filete", "gallardete", "gobelete", "inglete", "machete", "miquelete", "molete", "mosquete", "piquete", "ribete", "rodete", "rolete", "roquete", "sorvete", "vedete", "vendete")),
        RslpRuleWithSetExceptions("ica", 3, "", setOf("andarica", "botánica", "botica", "dialéctica", "dinámica", "física", "formica", "gráfica", "marica", "túnica")),
        RslpRuleWithSetExceptions("ico", 3, "", setOf("conico", "acetifico", "acidifico")),
        RslpRuleWithSetExceptions("exo", 3, "", setOf("arpexo", "arquexo", "asexo", "axexo", "azulexo", "badexo", "bafexo", "bocexo", "bosquexo", "boubexo", "cacarexo", "carrexo", "cascarexo", "castrexo", "convexo", "cotexo", "desexo", "despexo", "forcexo", "gabexo", "gargarexo", "gorgolexo", "inconexo", "manexo", "merexo", "narnexo", "padexo", "patexo", "sopexo", "varexo")),
        RslpRuleWithSetExceptions("exa", 3, "", setOf("airexa", "bandexa", "carrexa", "envexa", "igrexa", "larexa", "patexa", "presexa", "sobexa")),
        RslpRule("idão", 3, ""),
        RslpRuleWithSetExceptions("iño", 3, "o", setOf("camiño", "cariño", "comiño", "golfiño", "padriño", "sobriño", "viciño", "veciño")),
        RslpRuleWithSetExceptions("iña", 3, "a", setOf("camariña", "campiña", "entreliña", "espiña", "fariña", "moriña", "valiña")),
        RslpRule("ito", 3, ""),
        RslpRule("ita", 3, ""),
        RslpRuleWithSetExceptions("oide", 3, "", setOf("anaroide", "aneroide", "asteroide", "axoide", "cardioide", "celuloide", "coronoide", "discoide", "espermatozoide", "espiroide", "esquizoide", "esteroide", "glenoide", "linfoide", "hemorroide", "melaloide", "sacaroide", "tetraploide", "varioloide")),
        RslpRuleWithSetExceptions("ola", 3, "", setOf("aixola", "ampola", "argola", "arola", "arteríola", "bandola", "bítola", "bractéola", "cachola", "carambola", "carapola", "carola", "carrandiola", "catrapola", "cebola", "centola", "champola", "chatola", "cirola", "cítola", "consola", "corola", "empola", "escarola", "esmola", "estola", "fitola", "florícola", "garañola", "gárgola", "garxola", "glicocola", "góndola", "mariola", "marola", "michola", "pirola", "rebola", "rupícola", "saxícola", "sémola", "tachola", "tómbola")),
        RslpRuleWithSetExceptions("olo", 3, "", setOf("arrolo", "babiolo", "cacharolo", "caixarolo", "carolo", "carramolo", "cascarolo", "cirolo", "codrolo", "correolo", "cotrolo", "desconsolo", "rebolo", "repolo", "subsolo", "tixolo", "tómbolo", "torolo", "trémolo", "vacúolo", "xermolo", "zócolo")),
        RslpRuleWithSetExceptions("ote", 3, "", setOf("aigote", "alcaiote", "barbarote", "balote", "billote", "cachote", "camarote", "capote", "cebote", "chichote", "citote", "cocorote", "escote", "gañote", "garrote", "gavote", "lamote", "lapote", "larapote", "lingote", "lítote", "magote", "marrote", "matalote", "pandote", "paparote", "rebote", "tagarote", "zarrote")),
        RslpRuleWithSetExceptions("ota", 3, "", setOf("asíntota", "caiota", "cambota", "chacota", "compota", "creosota", "curota", "derrota", "díspota", "gamota", "maniota", "pelota", "picota", "pillota", "pixota", "queirota", "remota")),
        RslpRuleWithSetExceptions("cho", 3, "", setOf("abrocho", "arrocho", "carocho", "falucho", "bombacho", "borracho", "mostacho")),
        RslpRuleWithSetExceptions("cha", 3, "", setOf("borracha", "carracha", "estacha", "garnacha", "limacha", "remolacha", "abrocha")),
        RslpRuleWithSetExceptions("uco", 4, "", setOf("caduco", "estuco", "fachuco", "malluco", "saluco", "trabuco")),
        RslpRuleWithSetExceptions("uzo", 3, "", setOf("carriñouzo", "fachuzo", "mañuzo", "mestruzo", "tapuzo")),
        RslpRuleWithSetExceptions("uza", 3, "", setOf("barruza", "chamuza", "chapuza", "charamuza", "conduza", "deduza", "desluza", "entreluza", "induza", "reluza", "seduza", "traduza", "trasluza")),
        RslpRuleWithSetExceptions("uxa", 3, "", setOf("caramuxa", "carrabouxa", "cartuxa", "coruxa", "curuxa", "gaturuxa", "maruxa", "meruxa", "miruxa", "moruxa", "muruxa", "papuxa", "rabuxa", "trouxa")),
        RslpRuleWithSetExceptions("uxo", 3, "", setOf("caramuxo", "carouxo", "carrabouxo", "curuxo", "debuxo", "ganduxo", "influxo", "negouxo", "pertuxo", "refluxo")),
        RslpRuleWithSetExceptions("ello", 3, "", setOf("alborello", "artello", "botello", "cachafello", "calello", "casarello", "cazabello", "cercello", "cocerello", "concello", "consello", "desparello", "escaravello", "espello", "fedello", "fervello", "gagafello", "gorrobello", "nortello", "pendello", "troupello", "trebello")),
        RslpRuleWithSetExceptions("ella", 3, "", setOf("alborella", "bertorella", "bocatella", "botella", "calella", "cercella", "gadella", "grosella", "lentella", "movella", "nocella", "noitevella", "parella", "pelella", "percebella", "segorella", "sabella")),
    ),
    minWordSize = 0,
    suffixes = null,
)
private val STEP_NOUN: RslpStep = RslpStep(
    rules = arrayOf(
        RslpRuleWithSuffixExceptions("dade", 3, "", arrayOf("acridade", "calidade")),
        RslpRule("ificar", 2, ""),
        RslpRuleWithSuffixExceptions("eiro", 3, "", arrayOf("agoireiro", "bardalleiro", "braseiro", "barreiro", "canteiro", "capoeiro", "carneiro", "carteiro", "cinceiro", "faroleiro", "mareiro", "preguiceiro", "quinteiro", "raposeiro", "retranqueiro", "regueiro", "sineiro", "troleiro", "ventureiro")),
        RslpRuleWithSuffixExceptions("eira", 3, "", arrayOf("cabeleira", "canteira", "cocheira", "folleira", "milleira")),
        RslpRuleWithSuffixExceptions("ario", 3, "", arrayOf("armario", "calcario", "lionario", "salario")),
        RslpRuleWithSuffixExceptions("aria", 3, "", arrayOf("cetaria", "coronaria", "fumaria", "linaria", "lunaria", "parietaria", "saponaria", "serpentaria")),
        RslpRuleWithSuffixExceptions("ístico", 3, "", arrayOf("balístico", "ensaístico")),
        RslpRuleWithSuffixExceptions("ista", 3, "", arrayOf("batista", "ciclista", "fadista", "operista", "tenista", "verista")),
        RslpRuleWithSuffixExceptions("ado", 2, "", arrayOf("grado", "agrado")),
        RslpRuleWithSuffixExceptions("ato", 2, "", arrayOf("agnato")),
        RslpRuleWithSuffixExceptions("ido", 3, "", arrayOf("cándido", "cândido", "consolido", "decidido", "duvido", "marido", "rápido")),
        RslpRuleWithSuffixExceptions("ida", 3, "", arrayOf("bastida", "dúbida", "dubida", "duvida", "ermida", "éxida", "guarida", "lapicida", "medida", "morida")),
        RslpRule("ída", 3, ""),
        RslpRule("ido", 3, ""),
        RslpRuleWithSuffixExceptions("udo", 3, "", arrayOf("estudo", "escudo")),
        RslpRule("uda", 3, ""),
        RslpRuleWithSuffixExceptions("ada", 3, "", arrayOf("abada", "alhada", "allada", "pitada")),
        RslpRuleWithSuffixExceptions("dela", 3, "", arrayOf("cambadela", "cavadela", "forcadela", "erisipidela", "mortadela", "espadela", "fondedela", "picadela", "arandela", "candela", "cordela", "escudela", "pardela")),
        RslpRuleWithSuffixExceptions("ela", 3, "", arrayOf("canela", "capela", "cotela", "cubela", "curupela", "escarapela", "esparrela", "estela", "fardela", "flanela", "fornela", "franela", "gabela", "gamela", "gavela", "glumela", "granicela", "lamela", "lapela", "malvela", "manela", "manganela", "mexarela", "micela", "mistela", "novela", "ourela", "panela", "parcela", "pasarela", "patamela", "patela", "paxarela", "pipela", "pitela", "postela", "pubela", "restela", "sabela", "salmonela", "secuela", "sentinela", "soldanela", "subela", "temoncela", "tesela", "tixela", "tramela", "trapela", "varela", "vitela", "xanela", "xestela")),
        RslpRuleWithSuffixExceptions("ábel", 2, "", arrayOf("afábel", "fiábel")),
        RslpRuleWithSuffixExceptions("íbel", 2, "", arrayOf("críbel", "imposíbel", "posíbel", "fisíbel", "falíbel")),
        RslpRuleWithSuffixExceptions("nte", 3, "", arrayOf("alimente", "adiante", "acrescente", "elefante", "frequente", "freqüente", "gigante", "instante", "oriente", "permanente", "posante", "possante", "restaurante")),
        RslpRule("ncia", 3, ""),
        RslpRule("nza", 3, ""),
        RslpRuleWithSuffixExceptions("acia", 3, "", arrayOf("acracia", "audacia", "falacia", "farmacia")),
        RslpRuleWithSuffixExceptions("icia", 3, "", arrayOf("caricia", "delicia", "ledicia", "malicia", "milicia", "noticia", "pericia", "presbicia", "primicia", "regalicia", "sevicia", "tiricia")),
        RslpRuleWithSuffixExceptions("iza", 3, "", arrayOf("alvariza", "baliza", "cachiza", "caniza", "cañiza", "carbaliza", "carriza", "chamariza", "chapiza", "fraguiza", "latiza", "longaniza", "mañiza", "nabiza", "peliza", "preguiza", "rabiza")),
        RslpRuleWithSuffixExceptions("exar", 3, "", arrayOf("palmexar")),
        RslpRuleWithSuffixExceptions("ación", 2, "", arrayOf("aeración")),
        RslpRuleWithSuffixExceptions("ición", 3, "", arrayOf("condición", "gornición", "monición", "nutrición", "petición", "posición", "sedición", "volición")),
        RslpRule("ción", 3, "t"),
        RslpRuleWithSuffixExceptions("sión", 3, "s", arrayOf("abrasión", "alusión")),
        RslpRuleWithSuffixExceptions("azón", 2, "", arrayOf("armazón")),
        RslpRuleWithSuffixExceptions("ón", 3, "", arrayOf("abalón", "acordeón", "alción", "aldrabón", "alerón", "aliñón", "ambón", "bombón", "calzón", "campón", "canalón", "cantón", "capitón", "cañón", "centón", "ciclón", "collón", "colofón", "copón", "cotón", "cupón", "petón", "tirón", "tourón", "turón", "unción", "versión", "zubón", "zurrón")),
        RslpRuleWithSuffixExceptions("ona", 3, "", arrayOf("abandona", "acetona", "aleurona", "amazona", "anémona", "bombona", "cambona", "carona", "chacona", "charamona", "cincona", "condona", "cortisona", "cretona", "cretona", "detona", "estona", "fitohormona", "fregona", "gerona", "hidroquinona", "hormona", "lesiona", "madona", "maratona", "matrona", "metadona", "monótona", "neurona", "pamplona", "peptona", "poltrona", "proxesterona", "quinona", "quinona", "silicona", "sulfona")),
        RslpRuleWithSuffixExceptions("oa", 3, "", arrayOf("abandoa", "madroa", "barbacoa", "estoa", "airoa", "eiroa", "amalloa", "ámboa", "améndoa", "anchoa", "antinéboa", "avéntoa", "avoa", "bágoa", "balboa", "bisavoa", "boroa", "canoa", "caroa", "comadroa", "coroa", "éngoa", "espácoa", "filloa", "fírgoa", "grañoa", "lagoa", "lanzoa", "magoa", "mámoa", "morzoa", "noiteboa", "noraboa", "parañoa", "persoa", "queiroa", "rañoa", "táboa", "tataravoa", "teiroa")),
        RslpRule("aco", 3, ""),
        RslpRuleWithSuffixExceptions("aca", 3, "", arrayOf("alpaca", "barraca", "bullaca", "buraca", "carraca", "casaca", "cavaca", "cloaca", "entresaca", "ervellaca", "espinaca", "estaca", "farraca", "millaca", "pastinaca", "pataca", "resaca", "urraca", "purraca")),
        RslpRuleWithSuffixExceptions("al", 4, "", arrayOf("afinal", "animal", "estatal", "bisexual", "bissexual", "desleal", "fiscal", "formal", "pessoal", "persoal", "liberal", "postal", "virtual", "visual", "pontual", "puntual", "homosexual", "heterosexual")),
        RslpRuleWithSuffixExceptions("dor", 2, "", arrayOf("abaixador")),
        RslpRuleWithSuffixExceptions("tor", 3, "", arrayOf("autor", "motor", "pastor", "pintor")),
        RslpRuleWithSuffixExceptions("or", 2, "", arrayOf("asesor", "assessor", "favor", "mellor", "melhor", "redor", "rigor", "sensor", "tambor", "tumor")),
        RslpRuleWithSuffixExceptions("ora", 3, "", arrayOf("albacora", "anáfora", "áncora", "apisoadora", "ardora", "ascospora", "aurora", "avéspora", "bitácora", "canéfora", "cantimplora", "catáfora", "cepilladora", "demora", "descalcificadora", "diáspora", "empacadora", "epífora", "ecavadora", "escora", "eslora", "espora", "fotocompoñedora", "fotocopiadora", "grampadora", "isícora", "lavadora", "lixadora", "macrospora", "madrépora", "madrágora", "masora", "mellora", "metáfora", "microspora", "milépora", "milpéndora", "nécora", "oospora", "padeadora", "pasiflora", "pécora", "píldora", "pólvora", "ratinadora", "rémora", "retroescavadora", "sófora", "torradora", "trémbora", "uredospora", "víbora", "víncora", "zoospora")),
        RslpRuleWithSuffixExceptions("aría", 3, "", arrayOf("libraría")),
        RslpRuleWithSuffixExceptions("axe", 3, "", arrayOf("aluaxe", "amaraxe", "amperaxe", "bagaxe", "balaxe", "barcaxe", "borraxe", "bescaxe", "cabotaxe", "carraxe", "cartilaxe", "chantaxe", "colaxe", "coraxe", "carruaxe", "dragaxe", "embalaxe", "ensilaxe", "epistaxe", "fagundaxe", "fichaxe", "fogaxe", "forraxe", "fretaxe", "friaxe", "garaxe", "homenaxe", "leitaxe", "liñaxe", "listaxe", "maraxe", "marcaxe", "maridaxe", "masaxe", "miraxe", "montaxe", "pasaxe", "peaxe", "portaxe", "ramaxe", "rebelaxe", "rodaxe", "romaxe", "sintaxe", "sondaxe", "tiraxe", "vantaxe", "vendaxe", "viraxe")),
        RslpRule("dizo", 3, ""),
        RslpRuleWithSuffixExceptions("eza", 3, "", arrayOf("alteza", "beleza", "fereza", "fineza", "vasteza", "vileza")),
        RslpRuleWithSuffixExceptions("ez", 3, "", arrayOf("acidez", "adultez", "adustez", "avidez", "candidez", "mudez", "nenez", "nudez", "pomez")),
        RslpRule("engo", 3, ""),
        RslpRuleWithSuffixExceptions("ego", 3, "", arrayOf("corego", "derrego", "entrego", "lamego", "sarego", "sartego")),
        RslpRuleWithSuffixExceptions("oso", 3, "", arrayOf("afanoso", "algoso", "caldoso", "caloso", "cocoso", "ditoso", "favoso", "fogoso", "lamoso", "mecoso", "mocoso", "precioso", "rixoso", "venoso", "viroso", "xesoso")),
        RslpRuleWithSuffixExceptions("osa", 3, "", arrayOf("mucosa", "glicosa", "baldosa", "celulosa", "isoglosa", "nitrocelulosa", "levulosa", "ortosa", "pectosa", "preciosa", "sacarosa", "serosa", "ventosa")),
        RslpRuleWithSuffixExceptions("ume", 3, "", arrayOf("agrume", "albume", "alcume", "batume", "cacume", "cerrume", "chorume", "churume", "costume", "curtume", "estrume", "gafume", "legume", "perfume", "queixume", "zarrume")),
        RslpRuleWithSuffixExceptions("ura", 3, "", arrayOf("albura", "armadura", "imatura", "costura")),
        RslpRule("iñar", 3, ""),
        RslpRuleWithSuffixExceptions("il", 3, "", arrayOf("abril", "alfil", "anil", "atril", "badil", "baril", "barril", "brasil", "cadril", "candil", "cantil", "carril", "chamil", "chancil", "civil", "cubil", "dátil", "difícil", "dócil", "edil", "estéril", "fácil", "fráxil", "funil", "fusil", "grácil", "gradil", "hábil", "hostil", "marfil")),
        RslpRule("esco", 4, ""),
        RslpRule("isco", 4, ""),
        RslpRuleWithSuffixExceptions("ivo", 3, "", arrayOf("pasivo", "positivo", "passivo", "possessivo", "posesivo", "pexotarivo", "relativo")),
    ),
    minWordSize = 0,
    suffixes = null,
)
private val STEP_VERB: RslpStep = RslpStep(
    rules = arrayOf(
        RslpRule("aba", 2, ""),
        RslpRule("abade", 2, ""),
        RslpRule("ábade", 2, ""),
        RslpRule("abamo", 2, ""),
        RslpRule("ábamo", 2, ""),
        RslpRule("aban", 2, ""),
        RslpRule("ache", 2, ""),
        RslpRule("ade", 2, ""),
        RslpRule("an", 2, ""),
        RslpRule("ando", 2, ""),
        RslpRuleWithSuffixExceptions("ar", 2, "", arrayOf("azar", "bazar", "patamar")),
        RslpRule("arade", 2, ""),
        RslpRule("aramo", 2, ""),
        RslpRule("arán", 2, ""),
        RslpRule("aran", 2, ""),
        RslpRule("árade", 2, ""),
        RslpRule("aría", 2, ""),
        RslpRule("ariade", 2, ""),
        RslpRule("aríade", 2, ""),
        RslpRule("arian", 2, ""),
        RslpRule("ariamo", 2, ""),
        RslpRule("aron", 2, ""),
        RslpRule("ase", 2, ""),
        RslpRule("asede", 2, ""),
        RslpRule("ásede", 2, ""),
        RslpRule("asemo", 2, ""),
        RslpRule("ásemo", 2, ""),
        RslpRule("asen", 2, ""),
        RslpRule("avan", 2, ""),
        RslpRule("aríamo", 2, ""),
        RslpRule("assen", 2, ""),
        RslpRule("ássemo", 2, ""),
        RslpRule("eríamo", 2, ""),
        RslpRule("êssemo", 2, ""),
        RslpRule("iríamo", 3, ""),
        RslpRule("íssemo", 3, ""),
        RslpRule("áramo", 2, ""),
        RslpRule("árei", 2, ""),
        RslpRule("aren", 2, ""),
        RslpRule("aremo", 2, ""),
        RslpRule("aríei", 2, ""),
        RslpRule("ássei", 2, ""),
        RslpRule("ávamo", 2, ""),
        RslpRule("êramo", 1, ""),
        RslpRule("eremo", 1, ""),
        RslpRule("eríei", 1, ""),
        RslpRule("êssei", 1, ""),
        RslpRule("íramo", 3, ""),
        RslpRule("iremo", 3, ""),
        RslpRule("iríei", 3, ""),
        RslpRule("íssei", 3, ""),
        RslpRule("issen", 3, ""),
        RslpRule("endo", 1, ""),
        RslpRule("indo", 3, ""),
        RslpRule("ondo", 3, ""),
        RslpRule("arde", 2, ""),
        RslpRule("arei", 2, ""),
        RslpRule("aria", 2, ""),
        RslpRule("armo", 2, ""),
        RslpRule("asse", 2, ""),
        RslpRule("aste", 2, ""),
        RslpRule("ávei", 2, ""),
        RslpRule("erão", 1, ""),
        RslpRule("erde", 1, ""),
        RslpRule("erei", 1, ""),
        RslpRule("êrei", 1, ""),
        RslpRule("eren", 2, ""),
        RslpRule("eria", 1, ""),
        RslpRule("ermo", 1, ""),
        RslpRuleWithSuffixExceptions("este", 1, "", arrayOf("faroeste", "agreste")),
        RslpRule("íamo", 1, ""),
        RslpRuleWithSuffixExceptions("ian", 2, "", arrayOf("enfian", "eloxian", "ensaian")),
        RslpRule("irde", 2, ""),
        RslpRuleWithSuffixExceptions("irei", 3, "", arrayOf("admirei")),
        RslpRule("iren", 3, ""),
        RslpRule("iria", 3, ""),
        RslpRule("irmo", 3, ""),
        RslpRule("isse", 3, ""),
        RslpRule("iste", 4, ""),
        RslpRuleWithSuffixExceptions("iava", 1, "", arrayOf("ampliava")),
        RslpRule("amo", 2, ""),
        RslpRule("iona", 3, ""),
        RslpRuleWithSuffixExceptions("ara", 2, "", arrayOf("arara", "prepara")),
        RslpRuleWithSuffixExceptions("ará", 2, "", arrayOf("alvará", "bacará")),
        RslpRuleWithSuffixExceptions("are", 2, "", arrayOf("prepare")),
        RslpRuleWithSuffixExceptions("ava", 2, "", arrayOf("agrava")),
        RslpRule("emo", 2, ""),
        RslpRuleWithSuffixExceptions("era", 1, "", arrayOf("acelera", "espera")),
        RslpRule("erá", 1, ""),
        RslpRuleWithSuffixExceptions("ere", 1, "", arrayOf("espere")),
        RslpRule("íei", 1, ""),
        RslpRule("in", 3, ""),
        RslpRuleWithSuffixExceptions("imo", 3, "", arrayOf("reprimo", "intimo", "íntimo", "nimo", "queimo", "ximo")),
        RslpRuleWithSuffixExceptions("ira", 3, "", arrayOf("fronteira", "sátira")),
        RslpRule("ído", 3, ""),
        RslpRule("irá", 3, ""),
        RslpRuleWithSuffixExceptions("tizar", 4, "", arrayOf("alfabetizar")),
        RslpRuleWithSuffixExceptions("izar", 3, "", arrayOf("organizar")),
        RslpRuleWithSuffixExceptions("itar", 5, "", arrayOf("acreditar", "explicitar", "estreitar")),
        RslpRuleWithSuffixExceptions("ire", 3, "", arrayOf("adquire")),
        RslpRule("omo", 3, ""),
        RslpRule("ai", 2, ""),
        RslpRuleWithSuffixExceptions("ear", 4, "", arrayOf("alardear", "nuclear")),
        RslpRule("uei", 3, ""),
        RslpRule("uía", 5, "u"),
        RslpRule("ei", 3, ""),
        RslpRuleWithSuffixExceptions("er", 1, "", arrayOf("éter", "pier")),
        RslpRuleWithSuffixExceptions("eu", 1, "", arrayOf("chapeu")),
        RslpRuleWithSuffixExceptions("ia", 1, "", arrayOf("estória", "fatia", "acia", "praia", "elogia", "mania", "lábia", "aprecia", "polícia", "arredia", "cheia", "ásia")),
        RslpRule("ir", 3, ""),
        RslpRule("iu", 3, ""),
        RslpRule("eou", 5, ""),
        RslpRule("ou", 3, ""),
        RslpRule("i", 1, ""),
        RslpRuleWithSuffixExceptions("ede", 1, "", arrayOf("rede", "bípede", "céspede", "parede", "palmípede", "vostede", "hóspede", "adrede")),
        RslpRule("ei", 3, ""),
        RslpRule("en", 2, ""),
        RslpRule("erade", 1, ""),
        RslpRule("érade", 1, ""),
        RslpRule("eran", 2, ""),
        RslpRule("eramo", 1, ""),
        RslpRule("éramo", 1, ""),
        RslpRule("erán", 1, ""),
        RslpRule("ería", 1, ""),
        RslpRule("eriade", 1, ""),
        RslpRule("eríade", 1, ""),
        RslpRule("eriamo", 1, ""),
        RslpRule("erian", 1, ""),
        RslpRule("erían", 1, ""),
        RslpRule("eron", 1, ""),
        RslpRule("ese", 1, ""),
        RslpRule("esedes", 1, ""),
        RslpRule("ésedes", 1, ""),
        RslpRule("esemo", 1, ""),
        RslpRule("ésemo", 1, ""),
        RslpRule("esen", 1, ""),
        RslpRule("êssede", 1, ""),
        RslpRule("ía", 1, ""),
        RslpRule("iade", 1, ""),
        RslpRule("íade", 1, ""),
        RslpRule("iamo", 1, ""),
        RslpRule("ían", 1, ""),
        RslpRule("iche", 1, ""),
        RslpRule("ide", 1, ""),
        RslpRule("irade", 3, ""),
        RslpRule("írade", 3, ""),
        RslpRule("iramo", 3, ""),
        RslpRule("irán", 3, ""),
        RslpRule("iría", 3, ""),
        RslpRule("iriade", 3, ""),
        RslpRule("iríade", 3, ""),
        RslpRule("iriamo", 3, ""),
        RslpRule("irian", 3, ""),
        RslpRule("irían", 3, ""),
        RslpRule("iron", 3, ""),
        RslpRule("ise", 3, ""),
        RslpRule("isede", 3, ""),
        RslpRule("ísede", 3, ""),
        RslpRule("isemo", 3, ""),
        RslpRule("ísemo", 3, ""),
        RslpRule("isen", 3, ""),
        RslpRule("íssede", 3, ""),
        RslpRuleWithSuffixExceptions("tizar", 3, "", arrayOf("alfabetizar")),
        RslpRule("ondo", 3, ""),
    ),
    minWordSize = 0,
    suffixes = null,
)
private val STEP_VOWEL: RslpStep = RslpStep(
    rules = arrayOf(
        RslpRuleWithSuffixExceptions("gue", 2, "g", arrayOf("azougue", "dengue", "merengue", "nurague", "merengue", "rengue")),
        RslpRuleWithSuffixExceptions("que", 2, "c", arrayOf("alambique", "albaricoque", "abaroque", "alcrique", "almadraque", "almanaque", "arenque", "arinque", "baduloque", "ballestrinque", "betoque", "bivaque", "bloque", "bodaque", "bosque", "breque", "buque", "cacique", "cheque", "claque", "contradique", "coque", "croque", "dique", "duque", "enroque", "espeque", "estoque", "estoraque", "estraloque", "estrinque", "milicroque", "monicreque", "orinque", "arinque", "palenque", "parque", "penique", "picabeque", "pique", "psique", "raque", "remolque", "xeque", "repenique", "roque", "sotobosque", "tabique", "tanque", "toque", "traque", "truque", "vivaque", "xaque")),
        RslpRuleWithSuffixExceptions("a", 3, "", arrayOf("amasadela", "cerva")),
        RslpRuleWithSuffixExceptions("e", 3, "", arrayOf("marte")),
        RslpRuleWithSuffixExceptions("o", 3, "", arrayOf("barro", "fado", "cabo", "libro", "cervo")),
        RslpRule("â", 3, ""),
        RslpRuleWithSuffixExceptions("ã", 3, "", arrayOf("amanhã", "arapuã", "fã", "divã", "manhã")),
        RslpRule("ê", 3, ""),
        RslpRule("ô", 3, ""),
        RslpRule("á", 3, ""),
        RslpRule("é", 3, ""),
        RslpRule("ó", 3, ""),
        RslpRule("i", 3, ""),
    ),
    minWordSize = 0,
    suffixes = null,
)

internal open class RslpRule(
    val suffix: String,
    val minStemLength: Int,
    val replacement: String = "",
) {
    open fun matches(word: String): Boolean =
        word.length - suffix.length >= minStemLength && word.endsWith(suffix)

    fun apply(word: String): String =
        if (replacement.isEmpty()) {
            word.substring(0, word.length - suffix.length)
        } else {
            word.substring(0, word.length - suffix.length) + replacement
        }
}

internal class RslpRuleWithSetExceptions(
    suffix: String,
    minStemLength: Int,
    replacement: String,
    private val exceptions: Set<String>,
) : RslpRule(suffix, minStemLength, replacement) {
    override fun matches(word: String): Boolean =
        super.matches(word) && word !in exceptions
}

internal class RslpRuleWithSuffixExceptions(
    suffix: String,
    minStemLength: Int,
    replacement: String,
    private val exceptions: Array<String>,
) : RslpRule(suffix, minStemLength, replacement) {
    override fun matches(word: String): Boolean {
        if (!super.matches(word)) return false
        for (ex in exceptions) {
            if (word.endsWith(ex)) return false
        }
        return true
    }
}

internal class RslpStep(
    private val rules: Array<RslpRule>,
    minWordSize: Int,
    private val suffixes: Array<String>?,
) {
    private val min: Int = if (minWordSize == 0) {
        var computed = Int.MAX_VALUE
        for (r in rules) {
            val candidate = r.minStemLength + r.suffix.length
            if (candidate < computed) computed = candidate
        }
        computed
    } else {
        minWordSize
    }

    fun apply(word: String): String {
        if (word.length < min) return word
        if (suffixes != null) {
            var found = false
            for (s in suffixes) {
                if (word.endsWith(s)) {
                    found = true
                    break
                }
            }
            if (!found) return word
        }
        for (r in rules) {
            if (r.matches(word)) return r.apply(word)
        }
        return word
    }
}

private fun stemGalician(word: String): String {
    var s = STEP_PLURAL.apply(word)
    s = STEP_UNIFICATION.apply(s)
    s = STEP_ADVERB.apply(s)
    var oldLen: Int
    do {
        oldLen = s.length
        s = STEP_AUGMENTATIVE.apply(s)
    } while (s.length != oldLen)

    oldLen = s.length
    s = STEP_NOUN.apply(s)
    if (s.length == oldLen) {
        s = STEP_VERB.apply(s)
    }
    s = STEP_VOWEL.apply(s)
    return removeGalicianAccents(s)
}

private fun removeGalicianAccents(word: String): String {
    var out: StringBuilder? = null
    for (i in word.indices) {
        val ch = word[i]
        val mapped = when (ch) {
            'á' -> 'a'
            'é', 'ê' -> 'e'
            'í' -> 'i'
            'ó' -> 'o'
            'ú' -> 'u'
            else -> ch
        }
        if (mapped != ch) {
            val sb = out ?: StringBuilder(word.length).also {
                it.append(word, 0, i)
                out = it
            }
            sb.append(mapped)
        } else {
            out?.append(ch)
        }
    }
    return out?.toString() ?: word
}

/**
 * RSLP-based stemmer filter for Galician matching Apache Lucene's `GalicianStemFilter`.
 */
public class GalicianStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) {
            token
        } else {
            val stemmed = stemGalician(token.term)
            if (stemmed == token.term) token else token.copy(term = stemmed)
        }
    }
}

/**
 * Minimal plural-only RSLP stemmer filter for Galician matching Apache Lucene's
 * `GalicianMinimalStemFilter`.
 */
public class GalicianMinimalStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) {
            token
        } else {
            val stemmed = STEP_PLURAL.apply(token.term)
            if (stemmed == token.term) token else token.copy(term = stemmed)
        }
    }
}

/**
 * Galician [Analyzer]: [Uax29StandardTokenizer] -> [LowerCaseFilter] -> [StopFilter] ->
 * [GalicianStemFilter], matching Apache Lucene's `GalicianAnalyzer`.
 */
public class GalicianAnalyzer(
    private val stopWords: Set<String> = GalicianStopWords,
    private val stemExclusions: Set<String> = emptySet(),
) : Analyzer {
    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        LowerCaseFilter,
        StopFilter(stopWords),
        GalicianStemFilter(stemExclusions),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default stopword set for [GalicianAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = GalicianStopWords
    }
}
