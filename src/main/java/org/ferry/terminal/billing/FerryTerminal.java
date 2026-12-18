package org.ferry.terminal.billing;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.ferry.terminal.exception.DuplicateTicketException;
import org.ferry.terminal.exception.InsufficientFundsException;
import org.ferry.terminal.exception.InvalidEmailException;
import org.ferry.terminal.exception.TicketNotFoundException;
import org.ferry.terminal.model.FerryTicket;
import org.ferry.terminal.repository.TicketRepository;
import org.ferry.terminal.service.NotificationService;

/**
 * Сервисный слой (аналог Billing).
 *
 * Рефакторинг ЛР №4 ч.1: внутренняя HashMap удалена, хранение данных
 * делегировано слою доступа к данным — TicketRepository (JDBC + H2).
 * Репозиторий внедряется через конструктор (Dependency Injection),
 * класс не содержит ни строчки SQL и импортов java.sql.*.
 */
@RequiredArgsConstructor
public class FerryTerminal {

    // Глобальная статистика проведенных платежей (статика сохраняется)
    private static int totalOrdersCount = 0;
    private static double totalRevenue = 0.0;

    private final NotificationService notificationService;
    private final TicketRepository repository;

    /**
     * Регистрация клиента: делегирует сохранение репозиторию.
     * Некорректные данные в базу не попадают — исключения из ЛР3
     * выбрасываются ДО вызова repository.save().
     */
    public void registerTicket(String email, FerryTicket ticket)
            throws DuplicateTicketException {

        if (email == null || !email.matches("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")) {
            throw new InvalidEmailException("Некорректный email регистрации: '" + email + "'");
        }
        if (ticket == null) {
            throw new IllegalArgumentException("Билет не может быть null");
        }
        if (repository.findByEmail(email) != null) {
            throw new DuplicateTicketException("Пользователь с email " + email
                    + " уже зарегистрирован в FerryService!");
        }
        repository.save(email, ticket);
    }

    /**
     * Проведение оплаты по email: билет ищется в БД через репозиторий,
     * уведомление отправляется на email клиента.
     */
    public void processPaymentByEmail(String email)
            throws TicketNotFoundException, InsufficientFundsException {
        processPayment(email, email);
    }

    /**
     * Проведение оплаты с указанием контакта для уведомления
     * (email для EmailNotification, телефон для SmsNotification).
     */
    public void processPayment(String email, String contact)
            throws TicketNotFoundException, InsufficientFundsException {

        FerryTicket ticket = repository.findByEmail(email);
        if (ticket == null) {
            throw new TicketNotFoundException("Пользователь с email " + email
                    + " не зарегистрирован в FerryService!");
        }

        double finalPrice = ticket.calculateFinalPrice();

        if (ticket.getBalance() < finalPrice) {
            throw new InsufficientFundsException(String.format(
                    "Недостаточно средств у '%s': цена %.2f руб., баланс %.2f руб.",
                    ticket.getPassengerName(), finalPrice, ticket.getBalance()));
        }

        ticket.withdraw(finalPrice);
        repository.save(email, ticket); // сохраняем новый баланс в БД

        totalOrdersCount++;
        totalRevenue += finalPrice;

        String message = String.format(
                "Оплачен билет '%s'. Списано: %.2f руб. Услуг подключено: %d.",
                ticket.getTicketType(), finalPrice, ticket.getAppliedOptions().size());

        notificationService.sendNotification(message, contact);
    }

    /** Список всех билетов из БД (для UI и аналитики). */
    public List<FerryTicket> getAllTickets() {
        return repository.findAll();
    }

    public int getTotalClientsCount() {
        return repository.findAll().size();
    }

    // ============ Аналитика на Stream API (данные — из БД) ============

    /** 1. Фильтрация: VIP-клиенты, чей итоговый чек дороже заданной суммы. */
    public List<FerryTicket> findVipClients(double minAmount) {
        return repository.findAll().stream()
                .filter(ticket -> ticket.calculateFinalPrice() > minAmount)
                .toList();
    }

    /** 2. Агрегация: общая выручка по всей базе (ссылка на метод). */
    public double calculateTotalRevenue() {
        return repository.findAll().stream()
                .mapToDouble(FerryTicket::calculateFinalPrice)
                .sum();
    }

    /** 3. Статистика: количество билетов заданного типа. */
    public long countByTicketType(String ticketType) {
        return repository.findAll().stream()
                .filter(ticket -> ticket.getTicketType().equalsIgnoreCase(ticketType))
                .count();
    }

    /** 4. Группировка клиентов по типу билета. */
    public Map<String, List<FerryTicket>> groupByTicketType() {
        return repository.findAll().stream()
                .collect(Collectors.groupingBy(FerryTicket::getTicketType));
    }

    /** 5. Средний чек по базе. */
    public double calculateAverageCheck() {
        return repository.findAll().stream()
                .mapToDouble(FerryTicket::calculateFinalPrice)
                .average()
                .orElse(0.0);
    }

    // Геттеры статистики платежей
    public static int getTotalOrdersCount() {
        return totalOrdersCount;
    }

    public static double getTotalRevenue() {
        return totalRevenue;
    }

    public static void printGlobalStats() {
        System.out.println("\n========== СТАТИСТИКА ПАРОМНОГО ТЕРМИНАЛА ==========");
        System.out.println("Количество оплаченных билетов: " + getTotalOrdersCount());
        System.out.printf("Фактически собрано: %.2f руб.%n", getTotalRevenue());
        System.out.println("====================================================");
    }
}
