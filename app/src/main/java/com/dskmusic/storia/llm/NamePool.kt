package com.dskmusic.storia.llm

/**
 * Nombres de pila elegidos por el código, no por el modelo: un LLM pequeño repite los mismos nombres (medido con Qwen3 1.7B:
 * 14 distintos en 24 personajes, y peor aún si se le da la lista de los ya usados) o inventa fragmentos ("Ves", "Tal", "U.").
 */
object NamePool {
    private val f = listOf(
        "Marta", "Lucía", "Irene", "Nuria", "Carmen", "Inés", "Alba", "Clara", "Elena", "Paula", "Rosa", "Sara",
        "Julia", "Valeria", "Camila", "Renata", "Ximena", "Fátima", "Leila", "Amira", "Noor", "Yasmin", "Aiko", "Mei",
        "Hana", "Linh", "Anika", "Priya", "Devi", "Ingrid", "Freya", "Astrid", "Katya", "Irina", "Mila", "Nadia",
        "Olga", "Elisa", "Giulia", "Chiara", "Bianca", "Camille", "Margaux", "Odette", "Beatriz", "Joana", "Aroha", "Amara",
        "Zainab", "Imani", "Nia", "Siobhan", "Maeve", "Greta", "Hilda", "Dalia", "Esther", "Noa", "Thalia", "Selene",
        "Teresa", "Dolores", "Mariana", "Gala", "Violeta", "Soledad", "Abril", "Ainhoa", "Amaya", "Itziar", "Leire", "Naiara",
        "Uxue", "Maite", "Arantxa", "Begoña", "Cristina", "Gloria", "Lola", "Pilar", "Mercedes", "Raquel", "Silvia", "Verónica",
        "Yolanda", "Adriana", "Daniela", "Fernanda", "Gabriela", "Lorena", "Paloma", "Rocío", "Macarena", "Estela", "Candela", "Nerea",
        "Olalla", "Eugenia", "Celia", "Dafne", "Ariadna", "Bárbara", "Beatrice", "Caterina", "Donatella", "Federica", "Francesca", "Ilaria",
        "Lucrezia", "Paola", "Serena", "Simona", "Valentina", "Aurore", "Brigitte", "Colette", "Delphine", "Eloïse", "Geneviève", "Isaure",
        "Lucile", "Mathilde", "Noémie", "Océane", "Solène", "Ágata", "Catarina", "Filipa", "Inês", "Leonor", "Madalena", "Rita",
        "Sofía", "Anneli", "Birgit", "Elin", "Helga", "Karin", "Liv", "Maren", "Sanna", "Signe", "Tuva", "Ylva",
        "Agnieszka", "Beata", "Dorota", "Halina", "Jadwiga", "Lena", "Magda", "Oksana", "Tanya", "Vera", "Zoya", "Alina",
        "Darina", "Ludmila", "Svetlana", "Anastasia", "Eirini", "Kalliope", "Melina", "Sofia", "Zoe", "Aisha", "Dalal", "Hanan",
        "Jamila", "Layla", "Maryam", "Nour", "Rania", "Salma", "Samira", "Soraya", "Zahra", "Behnaz", "Golnar", "Mahsa",
        "Roxana", "Shirin", "Ayla", "Defne", "Elif", "Gül", "Melek", "Özlem", "Sevda", "Asha", "Deepa", "Kavya",
        "Lakshmi", "Meera", "Nisha", "Radha", "Sunita", "Tara", "Uma", "Anh", "Bao", "Lan", "Mai", "Thao",
        "Yuki", "Akari", "Chiyo", "Emi", "Haruka", "Kaori", "Miyu", "Noriko", "Sumire", "Ji-woo", "Min-ji", "Seo-yeon",
        "Soo-ah", "Ling", "Mulan", "Xia", "Lian", "Jia", "Fang", "Shu", "Aaliyah", "Abena", "Adaeze", "Chidi",
        "Folasade", "Kamaria", "Makena", "Nala", "Zuri", "Amina", "Binta", "Ife", "Thandiwe", "Wanjiru", "Aoife", "Bridget",
        "Caoimhe", "Deirdre", "Eilidh", "Fiona", "Isla", "Nessa", "Roisin", "Annika", "Elke", "Frieda", "Gisela",
        "Heidi", "Katrin", "Lotte", "Marlene", "Sieglinde", "Ursula", "Ruth", "Miriam", "Tamar", "Yael", "Rivka", "Hannah",
        "Leah", "Kailani", "Leilani", "Moana", "Mele", "Tiare", "Ayita", "Dakota", "Kaya", "Nayeli", "Talulah", "Winona",
        "Eleanor", "Beatrix", "Harriet", "Imogen", "Matilda", "Philippa", "Rosalind", "Winifred", "Ottilie", "Wilhelmina", "Cordelia", "Ondina",
        "Perla", "Nube", "Brisa", "Alma", "Aurora", "Celeste", "Estrella", "Iris", "Jazmín", "Lirio", "Luz", "Magnolia",
        "Marina", "Nieves", "Paz", "Rosario",
    )
    private val m = listOf(
        "Mateo", "Daniel", "Pablo", "Javier", "Íñigo", "Hugo", "Álvaro", "Rafael", "Tomás", "Andrés", "Gael", "Santiago",
        "Joaquín", "Emilio", "Lucas", "Marco", "Darío", "Enzo", "Luca", "Matteo", "Étienne", "Julien", "Thibault", "Rui",
        "Tiago", "Bjorn", "Leif", "Anders", "Soren", "Dmitri", "Nikolai", "Pavel", "Andrei", "Stavros", "Nikos", "Omar",
        "Karim", "Tariq", "Idris", "Dariush", "Kemal", "Arjun", "Ravi", "Hiroshi", "Kenji", "Taro", "Minh", "Kofi",
        "Kwame", "Tendai", "Ciaran", "Declan", "Fergus", "Konrad", "Matías", "Elías", "Gideon", "Ezra", "Tane", "Ramiro",
        "Cristóbal", "Leandro", "Aurelio", "Bruno", "Félix", "Adrián", "Alberto", "Alejandro", "Alonso", "Aitor", "Asier", "Borja",
        "Carlos", "Cayetano", "Claudio", "Diego", "Eduardo", "Enrique", "Ernesto", "Fabián", "Federico", "Fernando", "Gonzalo", "Gustavo",
        "Héctor", "Ignacio", "Iván", "Jaime", "Jorge", "Lorenzo", "Manuel", "Marcos", "Martín", "Nacho", "Nicolás", "Óscar",
        "Rodrigo", "Rubén", "Sergio", "Teodoro", "Ulises", "Valentín", "Víctor", "Xavier", "Yago", "Alessandro", "Antonio", "Cosimo",
        "Gianluca", "Giorgio", "Leonardo", "Massimo", "Paolo", "Piero", "Riccardo", "Salvatore", "Tommaso", "Vittorio", "Antoine", "Baptiste",
        "Clément", "Dorian", "Gaspard", "Hugues", "Lucien", "Mathieu", "Maxime", "Octave", "Rémy", "Sylvain", "Vincent", "Bento",
        "Duarte", "Gonçalo", "Nuno", "Vasco", "Axel", "Bengt", "Erik", "Gunnar", "Halvard", "Ivar", "Jonas", "Magnus",
        "Olaf", "Sten", "Torsten", "Ulf", "Wilhelm", "Bartek", "Czesław", "Jakub", "Kazimierz", "Marek", "Tadeusz", "Wojtek",
        "Boris", "Fyodor", "Gleb", "Igor", "Kirill", "Lev", "Maxim", "Oleg", "Rostislav", "Timur", "Vadim", "Yaroslav",
        "Alexios", "Dimitris", "Giorgos", "Kostas", "Leonidas", "Orestes", "Panos", "Theo", "Yannis", "Bashir", "Fadi", "Hamza",
        "Ibrahim", "Jalil", "Khaled", "Malik", "Nabil", "Rashid", "Samir", "Walid", "Yusuf", "Zayd", "Babak", "Cyrus",
        "Farhad", "Kian", "Parviz", "Reza", "Shahin", "Ahmet", "Baran", "Cem", "Deniz", "Emre", "Hakan", "Mehmet",
        "Selim", "Tolga", "Aditya", "Amar", "Gaurav", "Hari", "Kabir", "Mohan", "Nikhil", "Rohan", "Sanjay",
        "Vikram", "Binh", "Duc", "Khoa", "Nam", "Quang", "Tuan", "Akira", "Daichi",
        "Haruki", "Hideo", "Ichiro", "Kazuo", "Naoki", "Shin", "Yuto", "Min-jun", "Seong", "Do-yoon",
        "Wei", "Jun", "Hao", "Chen", "Feng", "Lei", "Tao", "Xiang", "Abayomi", "Chidi", "Chike",
        "Emeka", "Jabari", "Kabelo", "Mandla", "Nnamdi", "Sekou", "Tunde", "Zola", "Kwesi", "Obi", "Thabo", "Ahmed",
        "Brendan", "Cormac", "Donal", "Eamon", "Finn", "Liam", "Niall", "Oisin", "Ruairi", "Seamus", "Alasdair", "Angus",
        "Callum", "Duncan", "Euan", "Hamish", "Ewan", "Rory", "Lachlan", "Dieter", "Florian", "Gerhard", "Hans", "Jurgen",
        "Klaus", "Lukas", "Otto", "Rainer", "Stefan", "Wolfgang", "Abel", "Amos", "Benjamin", "Gabriel", "Isaac",
        "Jonah", "Levi", "Nathan", "Noam", "Tobias", "Kai", "Keanu", "Makoa", "Nalu", "Tama", "Ariki", "Hemi",
        "Ahanu", "Chayton", "Takoda", "Casimiro", "Eusebio", "Fabricio", "Gaspar", "Hilario", "Jeremías", "Lázaro", "Melchor", "Nemesio",
        "Octavio", "Policarpo", "Tadeo", "Venancio", "Atticus", "Cassian", "Edmund", "Felix", "Giles", "Hector", "Jasper", "Leopold",
        "Percival", "Quentin", "Silas", "Theodoric", "Ambrose", "Barnaby", "Caspian", "Evander", "Fabian", "Gawain",
    )

    /** Un nombre del género dado que no esté en [taken] (se compara sin mayúsculas); si ya se usaron todos, se repite uno cualquiera. */
    fun pick(gender: String, taken: Collection<String>): String {
        val all = if (gender == "m") m else f
        return all.filter { n -> taken.none { it.equals(n, true) } }.ifEmpty { all }.random()
    }

    /** Cambia [old] por [new] como palabra suelta en [text] (para que el texto de la historia mencione el nombre nuevo). */
    fun swap(text: String, old: String, new: String): String =
        if (old.isBlank() || old == new) text else Regex("(?<![\\p{L}])" + Regex.escape(old) + "(?![\\p{L}])").replace(text, new)
}
