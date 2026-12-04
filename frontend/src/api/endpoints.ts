import { request } from './client';
import type {
  CreateEventInput,
  EventStats,
  EventSummary,
  Notification,
  Order,
  Page,
  Payment,
  QueueStatus,
  SeatMap,
  Session,
  SimulatedPayment,
} from './types';

// One function per backend route. Components never build URLs themselves.

export const api = {
  // ---- account
  signIn: (email: string, password: string) =>
    request<Session>('/auth/login', { method: 'POST', body: { email, password } }),
  register: (email: string, password: string, displayName: string) =>
    request<Session>('/auth/register', { method: 'POST', body: { email, password, displayName } }),
  notifications: () => request<Notification[]>('/me/notifications'),

  // ---- browsing (no account needed)
  events: () => request<Page<EventSummary>>('/events?size=50'),
  event: (eventId: string) => request<EventSummary>(`/events/${eventId}`),
  seatMap: (eventId: string, signal?: AbortSignal) => request<SeatMap>(`/events/${eventId}/seats`, { signal }),
  seatStreamUrl: (eventId: string) => `/api/v1/events/${eventId}/seats/stream`,

  // ---- waiting room
  queueStatus: (eventId: string) => request<QueueStatus>(`/events/${eventId}/queue`),
  joinQueue: (eventId: string) => request<QueueStatus>(`/events/${eventId}/queue`, { method: 'POST' }),

  // ---- buying
  holdSeats: (eventId: string, seatIds: number[], idempotencyKey: string) =>
    request<Order>(`/events/${eventId}/holds`, {
      method: 'POST',
      body: { seatIds },
      headers: { 'Idempotency-Key': idempotencyKey },
    }),
  orders: () => request<Page<Order>>('/orders?size=50'),
  order: (orderId: string) => request<Order>(`/orders/${orderId}`),
  cancelOrder: (orderId: string) => request<Order>(`/orders/${orderId}/cancel`, { method: 'POST' }),
  startPayment: (orderId: string) => request<Payment>(`/orders/${orderId}/payments`, { method: 'POST' }),
  /** Development payment provider: reports the chosen outcome back through the real webhook path. */
  simulatePayment: (paymentId: string, outcome: 'SUCCESS' | 'FAILURE') =>
    request<SimulatedPayment>(`/mock-gateway/payments/${paymentId}/simulate`, {
      method: 'POST',
      body: { outcome },
    }),

  // ---- organizer
  ownedEvents: () => request<Page<EventSummary>>('/admin/events?size=50'),
  createEvent: (input: CreateEventInput) => request<EventSummary>('/admin/events', { method: 'POST', body: input }),
  publishEvent: (eventId: string) => request<EventSummary>(`/admin/events/${eventId}/publish`, { method: 'POST' }),
  eventStats: (eventId: string) => request<EventStats>(`/admin/events/${eventId}/stats`),
};
