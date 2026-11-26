package iscot.server;

/**
 * Latch de contagem decrescente com tempo limite (Requisito 2.2 do enunciado).
 * Desenvolvido de raiz com synchronized/wait/notifyAll (sem java.util.concurrent).
 */
public class ModifiedCountdownLatch {

	private int count;

	public ModifiedCountdownLatch(int count) {
		this.count = Math.max(0, count);
	}

	public synchronized void countdown() {
		if (count > 0) {
			count--;
			if (count == 0) {
				notifyAll();
			}
		}
	}

	public synchronized void await(int waitPeriod) throws InterruptedException {
		if (count <= 0) {
			return;
		}
		if (waitPeriod <= 0) {
			while (count > 0) {
				wait();
			}
			return;
		}

		long deadline = System.currentTimeMillis() + waitPeriod;
		while (count > 0) {
			long remaining = deadline - System.currentTimeMillis();
			if (remaining <= 0) {
				break;
			}
			wait(remaining);
		}
	}

	public synchronized int getCount() {
		return count;
	}
}
