package service;

import model.Ride;
import model.RideStatus;
import model.SeasonPass;
import model.StandardTicket;
import model.Ticket;
import model.Transaction;
import model.TurnstileEntry;
import model.VIPTicket;
import model.Visitor;

import java.io.Serializable;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The "Process Request" layer: all business rules live here, away from the menu.
 * Methods throw IllegalArgumentException / IllegalStateException with a readable
 * message when input is invalid or an operation is not allowed.
 */
public class ParkSystem implements Serializable {
    private static final long serialVersionUID = 1L;

    private final Map<String, Visitor> visitors = new LinkedHashMap<>();
    private final Map<String, Ticket> tickets = new LinkedHashMap<>();
    private final List<Transaction> transactions = new ArrayList<>();
    private final List<TurnstileEntry> entryLog = new ArrayList<>();
    private final List<Ride> rides = new ArrayList<>();

    private int visitorCounter = 0;
    private int ticketCounter = 0;
    private int transactionCounter = 0;

    public ParkSystem() {
        seedRides();
    }

    private void seedRides() {
        //             name               minH maxH minAge cap  vipOnly
        rides.add(new Ride("Kiddie Train",    80, 120,  2, 15, false));
        rides.add(new Ride("Carousel",        90, 200,  3, 30, false));
        rides.add(new Ride("Ferris Wheel",   110, 200,  5, 40, false));
        rides.add(new Ride("Roller Coaster", 130, 200, 10, 24, false));
        rides.add(new Ride("Drop Tower",     140, 200, 12, 20, false));
        rides.add(new Ride("VIP Sky Coaster",120, 200,  8, 10, true));
    }

    // ------------------------------------------------------------------
    // Lookups
    // ------------------------------------------------------------------

    public Visitor getVisitor(String visitorId) {
        Visitor v = visitors.get(normalize(visitorId));
        if (v == null) {
            throw new IllegalArgumentException("No visitor found with ID '" + visitorId.trim() + "'.");
        }
        return v;
    }

    public Ticket getTicket(String ticketId) {
        Ticket t = tickets.get(normalize(ticketId));
        if (t == null) {
            throw new IllegalArgumentException("No ticket found with ID '" + ticketId.trim() + "'.");
        }
        return t;
    }

    /** Rides are numbered from 1 in the menus. */
    public Ride getRide(int rideNumber) {
        if (rideNumber < 1 || rideNumber > rides.size()) {
            throw new IllegalArgumentException("Ride number must be between 1 and " + rides.size() + ".");
        }
        return rides.get(rideNumber - 1);
    }

    public List<Ride> getRides() {
        return Collections.unmodifiableList(rides);
    }

    public Collection<Ticket> getTickets() {
        return Collections.unmodifiableCollection(tickets.values());
    }

    public List<Transaction> getTransactions() {
        return Collections.unmodifiableList(transactions);
    }

    public List<TurnstileEntry> getEntryLog() {
        return Collections.unmodifiableList(entryLog);
    }

    public List<Ticket> getTicketsOf(String visitorId) {
        Visitor owner = getVisitor(visitorId);
        List<Ticket> result = new ArrayList<>();
        for (Ticket t : tickets.values()) {
            if (t.getOwner() == owner) {
                result.add(t);
            }
        }
        return result;
    }

    // ------------------------------------------------------------------
    // Feature 1: Ticket purchasing & management
    // ------------------------------------------------------------------

    public Visitor registerVisitor(String name, int age, int height) {
        String id = String.format("V-%03d", visitorCounter + 1);
        Visitor visitor = new Visitor(id, name, age, height); // validates the input
        visitorCounter++;
        visitors.put(id, visitor);
        return visitor;
    }

    /**
     * Sells a ticket and charges the visitor's wallet.
     * @param typeChoice 1 = Standard, 2 = VIP, 3 = Season Pass
     */
    public Ticket purchaseTicket(String visitorId, int typeChoice) {
        Visitor visitor = getVisitor(visitorId);
        String ticketId = String.format("T-%04d", ticketCounter + 1);
        LocalDate today = LocalDate.now();

        Ticket ticket;
        switch (typeChoice) {
            case 1:
                ticket = new StandardTicket(ticketId, visitor, today);
                break;
            case 2:
                ticket = new VIPTicket(ticketId, visitor, today);
                break;
            case 3:
                ticket = new SeasonPass(ticketId, visitor, today);
                break;
            default:
                throw new IllegalArgumentException("Unknown ticket type.");
        }

        double price = ticket.calculatePrice(); // polymorphic call
        if (!visitor.deductFunds(price)) {
            throw new IllegalStateException(String.format(Locale.US,
                    "Insufficient balance. %s costs PHP %,.2f but the wallet only has PHP %,.2f.",
                    ticket.getTypeName(), price, visitor.getWalletBalance()));
        }

        ticketCounter++;
        tickets.put(ticketId, ticket);
        recordTransaction(visitor, Transaction.Type.TICKET_PURCHASE, price, ticketId);
        return ticket;
    }

    /** Cancels an unused ticket and refunds the price to the visitor's wallet. */
    public double cancelTicket(String ticketId) {
        Ticket ticket = getTicket(ticketId);
        if (ticket.isCancelled()) {
            throw new IllegalStateException("Ticket " + ticket.getTicketId() + " is already cancelled.");
        }
        if (hasEntered(ticket)) {
            throw new IllegalStateException("Ticket " + ticket.getTicketId()
                    + " has already been used for park entry and cannot be refunded.");
        }
        double refund = ticket.calculatePrice();
        ticket.cancel();
        ticket.getOwner().addFunds(refund);
        recordTransaction(ticket.getOwner(), Transaction.Type.REFUND, refund, ticket.getTicketId());
        return refund;
    }

    private boolean hasEntered(Ticket ticket) {
        for (TurnstileEntry e : entryLog) {
            if (e.isGranted() && e.getTicketId().equals(ticket.getTicketId())) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------
    // Feature 2: Digital wallet
    // ------------------------------------------------------------------

    public void topUp(String visitorId, double amount) {
        Visitor visitor = getVisitor(visitorId);
        visitor.addFunds(amount); // validates that the amount is positive
        recordTransaction(visitor, Transaction.Type.TOP_UP, amount, "Wallet top-up");
    }

    // ------------------------------------------------------------------
    // Feature 3 & 4: Access validation, turnstile and queues
    // ------------------------------------------------------------------

    /** Scans a ticket at the park entrance and records the result in the turnstile log. */
    public boolean scanAtTurnstile(String ticketId) {
        Ticket ticket = getTicket(ticketId);
        boolean granted = ticket.scan();
        entryLog.add(new TurnstileEntry(ticket.getTicketId(), ticket.getOwner().getName(),
                ticket.getTypeName(), LocalDateTime.now(), granted));
        return granted;
    }

    /** Validates access first, then adds the visitor to the ride's queue. */
    public void joinQueue(String ticketId, int rideNumber) {
        Ticket ticket = getTicket(ticketId);
        Ride ride = getRide(rideNumber);
        if (!ticket.validateAccess(ride)) {
            throw new IllegalStateException("Access denied: " + ticket.getLastDenialReason());
        }
        if (!ride.joinQueue()) {
            throw new IllegalStateException(ride.getName() + " queue is full ("
                    + ride.getQueueCount() + "/" + ride.getCapacity() + ").");
        }
    }

    /** The next visitor in line boards the ride. */
    public void releaseNextFromQueue(int rideNumber) {
        Ride ride = getRide(rideNumber);
        if (!ride.leaveQueue()) {
            throw new IllegalStateException("The queue for " + ride.getName() + " is empty.");
        }
    }

    public void setRideStatus(int rideNumber, RideStatus status) {
        getRide(rideNumber).setStatus(status);
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private void recordTransaction(Visitor visitor, Transaction.Type type, double amount, String reference) {
        transactionCounter++;
        transactions.add(new Transaction(String.format("TX-%04d", transactionCounter),
                visitor.getVisitorId(), type, amount, reference, LocalDateTime.now()));
    }

    private static String normalize(String id) {
        return id == null ? "" : id.trim().toUpperCase();
    }
}
