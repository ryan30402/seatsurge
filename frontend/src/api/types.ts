// Shapes returned by the backend. Kept in one file so a contract change shows up as
// one diff and a wall of type errors, rather than a runtime surprise.

export type Role = 'USER' | 'ORGANIZER' | 'ADMIN';

export interface User {
  id: string;
  email: string;
  displayName: string;
  role: Role;
}

export interface Session {
  accessToken: string;
  tokenType: string;
  expiresAt: string;
  user: User;
}

export type EventStatus = 'DRAFT' | 'ON_SALE' | 'CLOSED';

export interface EventSummary {
  id: string;
  organizerId: string;
  title: string;
  description: string;
  venue: string;
  startsAt: string;
  salesStartAt: string;
  status: EventStatus;
  waitingRoomEnabled: boolean;
  maxTicketsPerOrder: number;
}

export interface Page<T> {
  items: T[];
  page: number;
  size: number;
  total: number;
}

export type SeatStatus = 'AVAILABLE' | 'HELD' | 'SOLD';

export interface Seat {
  id: number;
  section: string;
  row: string;
  number: number;
  priceCents: number;
  status: SeatStatus;
}

export interface SeatMap {
  eventId: string;
  seats: Seat[];
}

/** Pushed over Server-Sent Events whenever seats change hands. */
export interface SeatUpdate {
  eventId: string;
  seatIds: number[];
  status: SeatStatus;
}

export type OrderStatus = 'PENDING' | 'CONFIRMED' | 'CANCELLED' | 'EXPIRED';

export interface OrderItem {
  seatId: number;
  section: string;
  row: string;
  number: number;
  priceCents: number;
}

export interface Order {
  id: string;
  eventId: string;
  status: OrderStatus;
  totalCents: number;
  expiresAt: string;
  createdAt: string;
  confirmedAt: string | null;
  items: OrderItem[];
}

export type PaymentStatus = 'INITIATED' | 'SUCCEEDED' | 'FAILED' | 'REFUND_PENDING';

export interface Payment {
  id: string;
  orderId: string;
  status: PaymentStatus;
  amountCents: number;
}

export type PaymentOutcome = 'CONFIRMED' | 'FAILED' | 'REFUND_PENDING' | 'DUPLICATE' | 'IGNORED';

export interface SimulatedPayment {
  providerEventId: string;
  result: PaymentOutcome;
}

export type QueueState = 'NOT_REQUIRED' | 'NOT_QUEUED' | 'WAITING' | 'ADMITTED';

export interface QueueStatus {
  state: QueueState;
  position: number;
  admittedSecondsLeft: number;
}

export interface Notification {
  id: string;
  orderId: string;
  kind: string;
  message: string;
  createdAt: string;
}

export interface EventStats {
  eventId: string;
  available: number;
  held: number;
  sold: number;
  ticketsSold: number;
  revenueCents: number;
}

export interface SectionInput {
  name: string;
  rows: number;
  seatsPerRow: number;
  priceCents: number;
}

export interface CreateEventInput {
  title: string;
  description: string;
  venue: string;
  startsAt: string;
  salesStartAt: string;
  waitingRoomEnabled: boolean;
  maxTicketsPerOrder: number;
  sections: SectionInput[];
}
