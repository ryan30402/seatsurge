import type { ReactNode } from 'react';

interface TicketProps {
  /** The body of the ticket: what it admits you to. */
  children: ReactNode;
  /** The tear-off part past the perforation: price, status, or the action. */
  stub: ReactNode;
  tone?: 'default' | 'confirmed' | 'void';
}

/** A ticket with a perforated stub. The notches are cut with a CSS mask (see .ticket in app.css). */
export function Ticket({ children, stub, tone = 'default' }: TicketProps) {
  return (
    <article className={`ticket ticket--${tone}`}>
      <div className="ticket__body">{children}</div>
      <div className="ticket__stub">{stub}</div>
    </article>
  );
}
