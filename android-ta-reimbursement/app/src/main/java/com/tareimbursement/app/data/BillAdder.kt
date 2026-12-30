package com.tareimbursement.app.data

/** The person who added a bill. [key] stays the same for one person on a claim; [uid] is their sign-in id when known. */
data class Adder(val key: String, val name: String, val uid: String = "", val isSelf: Boolean = false)

/** What one person added to a claim. */
data class AdderTotal(val who: Adder, val bills: Int, val amount: Double)

/**
 * Works out who added each bill, the same way for the Excel statement, the claim screen and Insights:
 *  1. the sign-in id saved with the bill, shown with that person's current name on the claim;
 *  2. the name saved with the bill;
 *  3. nothing saved (entries made before v2.8): on a private claim it is the phone's owner; on a team
 *     claim it is the project owner, because team members are always signed in when they add bills.
 */
class BillAdders(private val people: List<TravellerEntity>, private val ownerUid: String = "", private val shared: Boolean = false, private val fallbackName: String = "") {
    private fun of(p: TravellerEntity) = Adder("p:" + p.uid, p.name, p.userUid, p.isSelf)

    fun of(addedBy: String, addedByUid: String): Adder {
        val name = addedBy.trim()
        if (addedByUid.isNotBlank()) {
            people.firstOrNull { it.userUid == addedByUid }?.let { return of(it) }
            // Not on the claim any more: keep the name saved with the bill.
            if (shared) return Adder("u:$addedByUid", name.ifBlank { "Former team member" }, addedByUid)
        }
        if (name.isNotBlank()) {
            people.firstOrNull { it.name.trim().equals(name, ignoreCase = true) }?.let { return of(it) }
            return Adder("n:" + name.lowercase(), name, addedByUid)
        }
        val first = (if (shared) people.firstOrNull { ownerUid.isNotBlank() && it.userUid == ownerUid } else null) ?: people.firstOrNull { it.isSelf }
        return first?.let(::of) ?: Adder("n:" + fallbackName.trim().lowercase(), fallbackName.trim())
    }

    fun of(e: ExpenseEntity): Adder = of(e.addedBy, e.addedByUid)

    /** Everyone who added at least one bill, highest sub-total first. */
    fun totals(bills: List<ExpenseEntity>): List<AdderTotal> = bills.groupBy { of(it) }
        .map { (who, list) -> AdderTotal(who, list.size, list.sumOf { it.amount ?: 0.0 }) }
        .sortedWith(compareByDescending<AdderTotal> { it.amount }.thenBy { it.who.name })

    companion object {
        fun of(t: TripEntity, people: List<TravellerEntity>, fallbackName: String = "") = BillAdders(people, t.ownerUid, t.shared, fallbackName)
    }
}
