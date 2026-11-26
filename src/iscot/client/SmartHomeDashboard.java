package iscot.client;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSlider;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

import iscot.client.gui.ACIcon;
import iscot.client.gui.ActionHistoryPanel;
import iscot.client.gui.IrrigationIcon;
import iscot.client.gui.LightIcon;
import iscot.client.gui.SensorControl;
import iscot.client.gui.VentilatorIcon;
import iscot.enums.AirConditioningMode;
import iscot.enums.Areas;
import iscot.enums.Type;
import iscot.events.AreaIrrigationOrderEvent;
import iscot.events.AreaLightingOrderEvent;
import iscot.events.AreaTemperatureOrderEvent;
import iscot.events.AreaVentilationOrderEvent;
import iscot.events.Event;
import iscot.events.GroundMoistureSensorEvent;
import iscot.events.HumiditySensorEvent;
import iscot.events.LightSensorEvent;
import iscot.events.TemperatureSensorEvent;
import iscot.server.Server;

/**
 * Dashboard unificada IscoT (Smart Home) ligada em tempo real ao Server via rede.
 *
 * Permite visualizar e controlar numa única janela todos os serviços inteligentes
 * da casa (Iluminação, Ventilação, Ar Condicionado e Irrigação) nas 5 divisões,
 * com:
 *  - Aba "Visão Geral": resumo interativo de todas as divisões e serviços;
 *  - Abas por divisão (LivingRoom, BedRoom, Kitchen, WC, Garden): controlos completos,
 *    ícones dinâmicos, botões de simulação manual e histórico de ações;
 *  - Monitor de eventos em tempo real no rodapé.
 *
 * Uso:
 *   java iscot.client.SmartHomeDashboard            (arranca servidor local no porto 8080)
 *   java iscot.client.SmartHomeDashboard <IP> <PORT> (liga a um servidor já ativo)
 */
public class SmartHomeDashboard {

	private static final DateTimeFormatter LOG_TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

	private final String host;
	private final int port;
	private final boolean embeddedServer;

	private Server server;
	private final List<Connection> connections = new ArrayList<>();
	private final List<Decider> deciders = new ArrayList<>();
	private final Map<Areas, RoomContext> rooms = new EnumMap<>(Areas.class);

	private JFrame frame;
	private JLabel statusLabel;
	private JTabbedPane tabbedPane;
	private JTextArea eventLogArea;

	public SmartHomeDashboard(String host, int port, boolean embeddedServer) {
		this.host = host;
		this.port = port;
		this.embeddedServer = embeddedServer;
	}

	public void launch() {
		SwingUtilities.invokeLater(() -> {
			try {
				UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
			} catch (Exception ignored) {}

			buildUI();
			frame.setVisible(true);

			// Arranca servidor/ligações fora da EDT para nunca bloquear a interface
			new Thread(this::startNetwork, "DashboardNetworkInit").start();
		});
	}

	private void buildUI() {
		frame = new JFrame("IscoT — Dashboard Casa Inteligente");
		frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
		frame.setPreferredSize(new Dimension(1180, 820));
		frame.setLayout(new BorderLayout(8, 8));

		// --- Cabeçalho ---
		JPanel header = new JPanel(new BorderLayout(10, 5));
		header.setBorder(BorderFactory.createEmptyBorder(10, 14, 6, 14));
		header.setBackground(new Color(30, 41, 59));

		JLabel titleLabel = new JLabel("IscoT — Gestão Domótica");
		titleLabel.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 18));
		titleLabel.setForeground(Color.WHITE);

		statusLabel = new JLabel("A iniciar ligações...");
		statusLabel.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 13));
		statusLabel.setForeground(new Color(203, 213, 225));

		header.add(titleLabel, BorderLayout.WEST);
		header.add(statusLabel, BorderLayout.EAST);
		frame.add(header, BorderLayout.NORTH);

		// --- Criar contextos por divisão ---
		tabbedPane = new JTabbedPane();
		JPanel overviewGrid = new JPanel(new GridLayout(2, 3, 12, 12));
		overviewGrid.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));

		for (Areas area : Areas.values()) {
			RoomContext ctx = new RoomContext(area);
			rooms.put(area, ctx);
			overviewGrid.add(ctx.overviewCard);
		}

		// Sexta célula da grelha 2x3: legenda rápida das regras automáticas do Decider
		overviewGrid.add(createRulesLegendCard());

		tabbedPane.addTab("Visão Geral", new JScrollPane(overviewGrid));
		for (Areas area : Areas.values()) {
			tabbedPane.addTab(areaLabel(area), new JScrollPane(rooms.get(area).detailPanel));
		}

		frame.add(tabbedPane, BorderLayout.CENTER);

		// --- Rodapé: Monitor de Eventos ---
		JPanel logPanel = new JPanel(new BorderLayout(4, 4));
		logPanel.setBorder(BorderFactory.createTitledBorder("Monitor de Eventos em Tempo Real"));
		eventLogArea = new JTextArea(6, 80);
		eventLogArea.setEditable(false);
		eventLogArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
		JScrollPane logScroll = new JScrollPane(eventLogArea);

		JButton clearLogBtn = new JButton("Limpar");
		clearLogBtn.addActionListener(e -> eventLogArea.setText(""));
		JPanel logActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 2));
		logActions.add(clearLogBtn);

		logPanel.add(logScroll, BorderLayout.CENTER);
		logPanel.add(logActions, BorderLayout.EAST);
		frame.add(logPanel, BorderLayout.SOUTH);

		frame.addWindowListener(new WindowAdapter() {
			@Override
			public void windowClosing(WindowEvent e) {
				shutdownNetwork();
			}
		});

		frame.pack();
		frame.setLocationRelativeTo(null);
	}

	private JPanel createRulesLegendCard() {
		JPanel card = new JPanel();
		card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
		card.setBorder(BorderFactory.createCompoundBorder(
				BorderFactory.createTitledBorder("Regras Automáticas (Decider)"),
				BorderFactory.createEmptyBorder(8, 10, 8, 10)));
		card.setBackground(new Color(248, 250, 252));

		String[] lines = {
			"• Luz < 50%  ->  Ligar lâmpada",
			"• Humidade Ar > 65%  ->  Ligar ventilação",
			"  (AC só entra em Ventilação se não estiver",
			"   em Aquecimento ou Frio)",
			"• Temperatura < 18 °C  ->  AC Aquecimento",
			"• Temperatura > 25 °C  ->  AC Frio",
			"• 18 °C <= Temp <= 25 °C  ->  AC Desligado",
			"• Humidade Solo < 35%  ->  Ligar rega (Garden)"
		};
		for (String line : lines) {
			JLabel lbl = new JLabel(line);
			lbl.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
			lbl.setAlignmentX(Component.LEFT_ALIGNMENT);
			card.add(lbl);
			card.add(Box.createVerticalStrut(4));
		}
		return card;
	}

	private void startNetwork() {
		if (embeddedServer) {
			server = new Server(port);
			Thread serverThread = new Thread(() -> {
				try {
					server.start();
				} catch (IOException e) {
					log("[Rede] Erro no servidor: " + e.getMessage());
				}
			}, "DashboardServer");
			serverThread.setDaemon(true);
			serverThread.start();
			try {
				Thread.sleep(350);
			} catch (InterruptedException ignored) {}
		}

		try {
			for (Areas area : Areas.values()) {
				RoomContext ctx = rooms.get(area);
				ctx.connectAll();
			}
			String modeText = embeddedServer
					? "Servidor local ativo em " + host + ":" + port + " (" + connections.size() + " dispositivos + " + deciders.size() + " decisores)"
					: "Ligado a " + host + ":" + port + " (" + connections.size() + " dispositivos + " + deciders.size() + " decisores)";
			SwingUtilities.invokeLater(() -> statusLabel.setText(modeText));
			log("[Sistema] Dashboard ligada com sucesso (" + modeText + ").");
		} catch (Exception e) {
			SwingUtilities.invokeLater(() -> statusLabel.setText("Erro de ligação: " + e.getMessage()));
			log("[Sistema] Falha ao ligar: " + e.getMessage());
		}
	}

	private void shutdownNetwork() {
		for (Connection c : connections) {
			c.close();
		}
		for (Decider d : deciders) {
			d.stop();
		}
		if (server != null) {
			server.stop();
		}
	}

	private void log(String message) {
		String line = "[" + LocalTime.now().format(LOG_TIME) + "] " + message + "\n";
		SwingUtilities.invokeLater(() -> {
			if (eventLogArea != null) {
				eventLogArea.append(line);
				eventLogArea.setCaretPosition(eventLogArea.getDocument().getLength());
			}
		});
	}

	private String areaLabel(Areas area) {
		switch (area) {
			case LivingRoom: return "Sala (LivingRoom)";
			case BedRoom:    return "Quarto (BedRoom)";
			case Kitchen:    return "Cozinha (Kitchen)";
			case WC:         return "WC";
			case Garden:     return "Jardim (Garden)";
			default:         return area.name();
		}
	}

	/**
	 * Agrupa todos os sensores, atuadores, decisor e cartões UI de uma divisão.
	 */
	private class RoomContext {
		final Areas area;
		final boolean isGarden;

		final JPanel overviewCard;
		final JPanel detailPanel;

		// Estado de sincronização entre sliders do resumo e sliders detalhados
		private boolean syncing = false;

		// Conexões de sensores desta área
		private Connection lightSensorConn;
		private Connection humiditySensorConn;
		private Connection tempSensorConn;
		private Connection groundSensorConn;

		// Componentes dos atuadores
		private LightIcon lightIcon;
		private ActionHistoryPanel lightHistory;
		private JLabel lightStateLabel;
		private JLabel overviewLightBadge;

		private VentilatorIcon ventilatorIcon;
		private ActionHistoryPanel ventilatorHistory;
		private JLabel ventilatorStateLabel;
		private JLabel overviewVentBadge;

		private ACIcon acIcon;
		private ActionHistoryPanel acHistory;
		private JLabel acStateLabel;
		private JLabel overviewAcBadge;

		private IrrigationIcon irrigationIcon;
		private ActionHistoryPanel irrigationHistory;
		private JLabel irrigationStateLabel;
		private JLabel overviewIrrigationBadge;

		RoomContext(Areas area) {
			this.area = area;
			this.isGarden = (area == Areas.Garden);

			this.overviewCard = new JPanel(new BorderLayout(6, 6));
			this.detailPanel = new JPanel(new GridLayout(2, 2, 12, 12));
			this.detailPanel.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));

			buildRoomPanels();
		}

		private void buildRoomPanels() {
			overviewCard.setBorder(BorderFactory.createCompoundBorder(
					BorderFactory.createTitledBorder(areaLabel(area)),
					BorderFactory.createEmptyBorder(6, 8, 6, 8)));

			JPanel summaryRows = new JPanel();
			summaryRows.setLayout(new BoxLayout(summaryRows, BoxLayout.Y_AXIS));

			// 1. Serviço de Iluminação (todas as áreas)
			lightIcon = new LightIcon();
			lightHistory = new ActionHistoryPanel();
			lightStateLabel = new JLabel("Estado: Desligada", SwingConstants.CENTER);
			overviewLightBadge = createBadge("Luz: Desligada", false);

			JSlider[] lightSummarySlider = new JSlider[1];
			SensorControl lightControl = new SensorControl(
					"☀", "Luminosidade", "%", 0, 100, 1, 70,
					val -> {
						syncSlider(lightSummarySlider[0], (int) Math.round(val));
						sendSensorEvent(lightSensorConn,
								new LightSensorEvent(devId(lightSensorConn), area, val));
					});
			lightSummarySlider[0] = addOverviewSensorRow(summaryRows, "Luz (%)", 0, 100, 70,
					overviewLightBadge, val -> lightControl.setValor(val));

			JButton btnLight = new JButton("Alternar Luz Manualmente");
			btnLight.addActionListener(e -> applyLightOrder(
					new AreaLightingOrderEvent("manual", area, !lightIcon.isLigada())));
			detailPanel.add(createServiceCard("Iluminação", lightControl, lightIcon,
					lightStateLabel, btnLight, lightHistory));

			if (!isGarden) {
				// 2. Serviço de Ventilação (áreas interiores)
				ventilatorIcon = new VentilatorIcon();
				ventilatorHistory = new ActionHistoryPanel();
				ventilatorStateLabel = new JLabel("Estado: Desligado", SwingConstants.CENTER);
				overviewVentBadge = createBadge("Ventilador: Desligado", false);

				JSlider[] humSummarySlider = new JSlider[1];
				SensorControl humControl = new SensorControl(
						"☁", "Humidade do Ar", "%", 0, 100, 1, 50,
						val -> {
							syncSlider(humSummarySlider[0], (int) Math.round(val));
							sendSensorEvent(humiditySensorConn,
									new HumiditySensorEvent(devId(humiditySensorConn), area, val));
						});
				humSummarySlider[0] = addOverviewSensorRow(summaryRows, "Humidade (%)", 0, 100, 50,
						overviewVentBadge, val -> humControl.setValor(val));

				JButton btnVent = new JButton("Alternar Ventilador Manualmente");
				btnVent.addActionListener(e -> applyVentilationOrder(
						new AreaVentilationOrderEvent("manual", area, !ventilatorIcon.isLigado())));
				detailPanel.add(createServiceCard("Ventilação", humControl, ventilatorIcon,
						ventilatorStateLabel, btnVent, ventilatorHistory));

				// 3. Serviço de Ar Condicionado (áreas interiores)
				acIcon = new ACIcon();
				acHistory = new ActionHistoryPanel();
				acStateLabel = new JLabel("Modo: Desligado", SwingConstants.CENTER);
				overviewAcBadge = createBadge("AC: Desligado", false);

				JSlider[] tempSummarySlider = new JSlider[1];
				SensorControl tempControl = new SensorControl(
						"🌡", "Temperatura", "°C", -10, 50, 1, 22,
						val -> {
							syncSlider(tempSummarySlider[0], (int) Math.round(val));
							sendSensorEvent(tempSensorConn,
									new TemperatureSensorEvent(devId(tempSensorConn), area, val));
						});
				tempSummarySlider[0] = addOverviewSensorRow(summaryRows, "Temp (°C)", -10, 50, 22,
						overviewAcBadge, val -> tempControl.setValor(val));

				AirConditioningMode[] modos = {
					AirConditioningMode.Aquecimento,
					AirConditioningMode.Frio,
					AirConditioningMode.Ventilação,
					AirConditioningMode.Desligado
				};
				final int[] modoIdx = { 0 };
				JButton btnAc = new JButton("Alternar Modo AC");
				btnAc.addActionListener(e -> {
					AirConditioningMode prox = modos[modoIdx[0] % modos.length];
					modoIdx[0]++;
					applyTempOrder(new AreaTemperatureOrderEvent("manual", area, prox));
				});
				detailPanel.add(createServiceCard("Ar Condicionado", tempControl, acIcon,
						acStateLabel, btnAc, acHistory));

				// 4ª célula vazia informativa no interior
				JPanel infoCell = new JPanel(new BorderLayout());
				infoCell.setBorder(BorderFactory.createTitledBorder("Informação da Divisão"));
				JLabel infoLbl = new JLabel(
						"<html><center>Divisão interior: <b>" + area.name() + "</b><br><br>"
						+ "Sensores ativos: Luz, Humidade Ar, Temperatura.<br>"
						+ "Atuadores: Lâmpada, Ventilador, Ar Condicionado.</center></html>",
						SwingConstants.CENTER);
				infoCell.add(infoLbl, BorderLayout.CENTER);
				detailPanel.add(infoCell);
			} else {
				// 2. Serviço de Irrigação (Jardim)
				irrigationIcon = new IrrigationIcon();
				irrigationHistory = new ActionHistoryPanel();
				irrigationStateLabel = new JLabel("Estado: Desativada", SwingConstants.CENTER);
				overviewIrrigationBadge = createBadge("Rega: Desativada", false);

				JSlider[] groundSummarySlider = new JSlider[1];
				SensorControl groundControl = new SensorControl(
						"🌱", "Humidade do Solo", "%", 0, 100, 1, 40,
						val -> {
							syncSlider(groundSummarySlider[0], (int) Math.round(val));
							sendSensorEvent(groundSensorConn,
									new GroundMoistureSensorEvent(devId(groundSensorConn), area, val));
						});
				groundSummarySlider[0] = addOverviewSensorRow(summaryRows, "Solo (%)", 0, 100, 40,
						overviewIrrigationBadge, val -> groundControl.setValor(val));

				JButton btnIrr = new JButton("Alternar Rega Manualmente");
				btnIrr.addActionListener(e -> applyIrrigationOrder(
						new AreaIrrigationOrderEvent("manual", area, !irrigationIcon.isAtiva())));
				detailPanel.add(createServiceCard("Irrigação", groundControl, irrigationIcon,
						irrigationStateLabel, btnIrr, irrigationHistory));

				JPanel infoCell = new JPanel(new BorderLayout());
				infoCell.setBorder(BorderFactory.createTitledBorder("Informação do Jardim"));
				JLabel infoLbl = new JLabel(
						"<html><center>Divisão exterior: <b>Garden</b><br><br>"
						+ "Sensores ativos: Luz e Humidade do Solo.<br>"
						+ "Atuadores: Lâmpada e Sistema de Rega.</center></html>",
						SwingConstants.CENTER);
				infoCell.add(infoLbl, BorderLayout.CENTER);
				detailPanel.add(infoCell);
				detailPanel.add(new JPanel());
			}

			JButton openBtn = new JButton("Abrir detalhes e histórico →");
			openBtn.addActionListener(e -> {
				int idx = area.ordinal() + 1; // +1 por causa da aba "Visão Geral"
				if (idx < tabbedPane.getTabCount()) {
					tabbedPane.setSelectedIndex(idx);
				}
			});

			overviewCard.add(summaryRows, BorderLayout.CENTER);
			overviewCard.add(openBtn, BorderLayout.SOUTH);
		}

		private JPanel createServiceCard(
				String title,
				SensorControl sensorControl,
				Component actuatorIcon,
				JLabel stateLabel,
				JButton manualButton,
				ActionHistoryPanel historyPanel) {

			JPanel card = new JPanel(new BorderLayout(8, 8));
			card.setBorder(BorderFactory.createTitledBorder(title + " — " + area.name()));

			JPanel topControls = new JPanel(new BorderLayout(8, 4));
			topControls.add(sensorControl, BorderLayout.CENTER);

			JPanel actuatorBox = new JPanel(new BorderLayout(4, 4));
			actuatorBox.add(actuatorIcon, BorderLayout.CENTER);
			stateLabel.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
			actuatorBox.add(stateLabel, BorderLayout.SOUTH);
			topControls.add(actuatorBox, BorderLayout.EAST);

			JPanel bottomBox = new JPanel(new BorderLayout(4, 4));
			bottomBox.add(manualButton, BorderLayout.NORTH);
			bottomBox.add(historyPanel, BorderLayout.CENTER);

			card.add(topControls, BorderLayout.NORTH);
			card.add(bottomBox, BorderLayout.CENTER);
			return card;
		}

		private JSlider addOverviewSensorRow(
				JPanel container,
				String label,
				int min,
				int max,
				int initial,
				JLabel badge,
				java.util.function.IntConsumer onUserSlide) {

			JPanel row = new JPanel(new BorderLayout(6, 2));
			row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 46));

			JLabel nameLbl = new JLabel(label);
			nameLbl.setPreferredSize(new Dimension(92, 24));
			nameLbl.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));

			JSlider slider = new JSlider(min, max, initial);
			JLabel valLbl = new JLabel(String.valueOf(initial), SwingConstants.RIGHT);
			valLbl.setPreferredSize(new Dimension(34, 24));

			slider.addChangeListener(e -> {
				valLbl.setText(String.valueOf(slider.getValue()));
				if (!syncing && !slider.getValueIsAdjusting()) {
					syncing = true;
					try {
						onUserSlide.accept(slider.getValue());
					} finally {
						syncing = false;
					}
				}
			});

			JPanel left = new JPanel(new BorderLayout(4, 0));
			left.add(nameLbl, BorderLayout.WEST);
			left.add(slider, BorderLayout.CENTER);
			left.add(valLbl, BorderLayout.EAST);

			row.add(left, BorderLayout.CENTER);
			row.add(badge, BorderLayout.SOUTH);

			container.add(row);
			container.add(Box.createVerticalStrut(6));
			return slider;
		}

		private void syncSlider(JSlider slider, int value) {
			if (slider == null || syncing) return;
			SwingUtilities.invokeLater(() -> {
				if (syncing) return;
				syncing = true;
				try {
					slider.setValue(value);
				} finally {
					syncing = false;
				}
			});
		}

		private JLabel createBadge(String text, boolean active) {
			JLabel badge = new JLabel(text, SwingConstants.LEFT);
			badge.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 11));
			updateBadgeStyle(badge, text, active);
			return badge;
		}

		private void updateBadgeStyle(JLabel badge, String text, boolean active) {
			badge.setText("● " + text);
			badge.setForeground(active ? new Color(22, 130, 60) : new Color(100, 116, 139));
		}

		void connectAll() throws IOException, ClassNotFoundException {
			// 1. Atuadores
			Connection lightActConn = new Connection(host, port, Type.ACTUATOR, area, event -> {
				if (event instanceof AreaLightingOrderEvent) {
					applyLightOrder((AreaLightingOrderEvent) event);
				}
			});
			lightActConn.start();
			connections.add(lightActConn);

			if (!isGarden) {
				Connection ventConn = new Connection(host, port, Type.ACTUATOR, area, event -> {
					if (event instanceof AreaVentilationOrderEvent) {
						applyVentilationOrder((AreaVentilationOrderEvent) event);
					}
				});
				ventConn.start();
				connections.add(ventConn);

				Connection acConn = new Connection(host, port, Type.ACTUATOR, area, event -> {
					if (event instanceof AreaTemperatureOrderEvent) {
						applyTempOrder((AreaTemperatureOrderEvent) event);
					} else if (event instanceof AreaVentilationOrderEvent) {
						applyAcVentilationOrder((AreaVentilationOrderEvent) event);
					}
				});
				acConn.start();
				connections.add(acConn);
			} else {
				Connection irrConn = new Connection(host, port, Type.ACTUATOR, area, event -> {
					if (event instanceof AreaIrrigationOrderEvent) {
						applyIrrigationOrder((AreaIrrigationOrderEvent) event);
					}
				});
				irrConn.start();
				connections.add(irrConn);
			}

			// 2. Decisor da divisão
			Decider decider = new Decider(host, port, area);
			decider.start();
			deciders.add(decider);

			// 3. Sensores
			lightSensorConn = new Connection(host, port, Type.SENSOR, area, null);
			lightSensorConn.start();
			connections.add(lightSensorConn);

			if (!isGarden) {
				humiditySensorConn = new Connection(host, port, Type.SENSOR, area, null);
				humiditySensorConn.start();
				connections.add(humiditySensorConn);

				tempSensorConn = new Connection(host, port, Type.SENSOR, area, null);
				tempSensorConn.start();
				connections.add(tempSensorConn);
			} else {
				groundSensorConn = new Connection(host, port, Type.SENSOR, area, null);
				groundSensorConn.start();
				connections.add(groundSensorConn);
			}
		}

		private String devId(Connection conn) {
			return (conn != null && conn.getAssignedDeviceId() != null)
					? conn.getAssignedDeviceId() : "local";
		}

		private void sendSensorEvent(Connection conn, Event event) {
			log("[Sensor @" + area + "] Enviou: " + event);
			if (conn != null) {
				try {
					conn.sendEvent(event);
				} catch (IOException e) {
					log("[Erro @" + area + "] Falha ao enviar evento: " + e.getMessage());
				}
			}
		}

		private void applyLightOrder(AreaLightingOrderEvent evento) {
			SwingUtilities.invokeLater(() -> {
				boolean ligar = evento.isTurnOn();
				if (lightIcon.isLigada() == ligar) return;
				lightIcon.setLigada(ligar);
				String acao = ligar ? "Lâmpada ligada" : "Lâmpada desligada";
				lightHistory.addAction(acao);
				lightStateLabel.setText("Estado: " + (ligar ? "Ligada" : "Desligada"));
				updateBadgeStyle(overviewLightBadge, "Luz: " + (ligar ? "Ligada" : "Desligada"), ligar);
				log("[Atuador Luz @" + area + "] " + acao);
			});
		}

		private void applyVentilationOrder(AreaVentilationOrderEvent evento) {
			SwingUtilities.invokeLater(() -> {
				boolean ligar = evento.isTurnOn();
				if (ventilatorIcon.isLigado() == ligar) return;
				ventilatorIcon.setLigado(ligar);
				String acao = ligar ? "Ventilador ligado" : "Ventilador desligado";
				ventilatorHistory.addAction(acao);
				ventilatorStateLabel.setText("Estado: " + (ligar ? "Ligado" : "Desligado"));
				updateBadgeStyle(overviewVentBadge, "Ventilador: " + (ligar ? "Ligado" : "Desligado"), ligar);
				log("[Atuador Ventilação @" + area + "] " + acao);
			});
		}

		private void applyTempOrder(AreaTemperatureOrderEvent evento) {
			SwingUtilities.invokeLater(() -> {
				AirConditioningMode modo = evento.getMode();
				if (acIcon.getModo() == modo) return;
				acIcon.setModo(modo);
				boolean ativo = modo != AirConditioningMode.Desligado;
				String acao = ativo ? "Ar condicionado em modo " + modo : "Ar condicionado desligado";
				acHistory.addAction(acao);
				acStateLabel.setText("Modo: " + modo);
				updateBadgeStyle(overviewAcBadge, "AC: " + modo, ativo);
				log("[Atuador AC @" + area + "] " + acao);
			});
		}

		private void applyAcVentilationOrder(AreaVentilationOrderEvent evento) {
			SwingUtilities.invokeLater(() -> {
				AirConditioningMode atual = acIcon.getModo();
				if (evento.isTurnOn()) {
					if (atual == AirConditioningMode.Aquecimento || atual == AirConditioningMode.Frio) {
						log("[Atuador AC @" + area + "] Ignorou ventilação (já está em " + atual + ")");
						return;
					}
					if (atual == AirConditioningMode.Ventilação) return;
					acIcon.setModo(AirConditioningMode.Ventilação);
					String acao = "Ar condicionado em modo " + AirConditioningMode.Ventilação;
					acHistory.addAction(acao);
					acStateLabel.setText("Modo: " + AirConditioningMode.Ventilação);
					updateBadgeStyle(overviewAcBadge, "AC: " + AirConditioningMode.Ventilação, true);
					log("[Atuador AC @" + area + "] " + acao);
				} else if (atual == AirConditioningMode.Ventilação) {
					acIcon.setModo(AirConditioningMode.Desligado);
					String acao = "Ar condicionado desligado";
					acHistory.addAction(acao);
					acStateLabel.setText("Modo: Desligado");
					updateBadgeStyle(overviewAcBadge, "AC: Desligado", false);
					log("[Atuador AC @" + area + "] " + acao);
				}
			});
		}

		private void applyIrrigationOrder(AreaIrrigationOrderEvent evento) {
			SwingUtilities.invokeLater(() -> {
				boolean ligar = evento.isTurnOn();
				if (irrigationIcon.isAtiva() == ligar) return;
				irrigationIcon.setAtiva(ligar);
				String acao = ligar ? "Rega ativada" : "Rega desativada";
				irrigationHistory.addAction(acao);
				irrigationStateLabel.setText("Estado: " + (ligar ? "Ativa" : "Desativada"));
				updateBadgeStyle(overviewIrrigationBadge, "Rega: " + (ligar ? "Ativa" : "Desativada"), ligar);
				log("[Atuador Rega @" + area + "] " + acao);
			});
		}
	}

	public static void main(String[] args) {
		String host = "localhost";
		int port = Server.DEFAULT_PORT;
		boolean embedded = true;

		if (args.length >= 2) {
			host = args[0];
			port = Integer.parseInt(args[1]);
			embedded = false;
		} else if (args.length == 1) {
			port = Integer.parseInt(args[0]);
		}

		new SmartHomeDashboard(host, port, embedded).launch();
	}
}
