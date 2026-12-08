package iscot.client;

import iscot.events.Event;

/**
 * Quem implementa esta interface (decisores e atuadores) é avisado
 * sempre que chega um evento do servidor.
 */
public interface EventListener {
	void onEventReceived(Event event);
}
