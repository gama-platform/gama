/*******************************************************************************************************
 *
 * PlayMusicSkill.java, in gama.extension.sound, is part of the source code of the GAMA modeling and simulation
 * platform .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.sound.music;

import javax.sound.midi.MidiChannel;
import javax.sound.midi.MidiSystem;
import javax.sound.midi.MidiUnavailableException;
import javax.sound.midi.Synthesizer;

import gama.annotations.doc;
import gama.annotations.skill;
import gama.annotations.support.IConcept;
import gama.api.kernel.skill.Skill;
import gama.dev.DEBUG;

/**
 * The Class PlayMusicSkill.
 */
@skill (
		name = IPlayMusic.MUSIC_SKILL,
		concept = { IConcept.NETWORK, IConcept.COMMUNICATION, IConcept.SKILL },
		doc = @doc ("Skill allowing agents to output sounds"))
public class PlayMusicSkill extends Skill implements IPlayMusic {

	/** The volume. */
	public int volume = 200;

	/** The synthetiseur opened by this instance; {@code null} once disposed. */
	private volatile Synthesizer synthetiseur;

	/** The canal; {@code null} if no synthesizer could be opened, or once disposed. */
	private volatile MidiChannel canal;

	/**
	 * Instantiates a new play music skill.
	 */
	public PlayMusicSkill() {

		try {
			// On récupère le synthétiseur, on l'ouvre et on obtient un canal
			synthetiseur = MidiSystem.getSynthesizer();
			synthetiseur.open();
		} catch (final MidiUnavailableException ex) {
			DEBUG.OUT(ex);
		}
		canal = synthetiseur.getChannels()[0];

		// On initialise l'instrument 0 (le piano) pour le canal
		canal.programChange(0);
	}

	/**
	 * Note on.
	 *
	 * @param note
	 *            the note
	 */
	// Joue la note dont le numéro est en paramètre
	public void note_on(final int note) {
		final MidiChannel c = canal;
		if (c != null) { c.noteOn(note, volume); }
	}

	/**
	 * Note off.
	 *
	 * @param note
	 *            the note
	 */
	// Arrête de jouer la note dont le numéro est en paramètre
	public void note_off(final int note) {
		final MidiChannel c = canal;
		if (c != null) { c.noteOff(note); }
	}

	/**
	 * Sets the instrument.
	 *
	 * @param instru
	 *            the new instrument
	 */
	// Set le type d'instrument dont le numéro MIDI est précisé en paramètre
	public void set_instrument(final int instru) {
		final MidiChannel c = canal;
		if (c != null) { c.programChange(instru); }
	}

	/**
	 * Silences the channel and closes the synthesizer opened by this instance. Called when the owning species is
	 * disposed; repeated calls do nothing. Failures are logged, so they never interrupt the species' teardown.
	 */
	@Override
	public void dispose() {
		final MidiChannel c;
		final Synthesizer s;
		synchronized (this) {
			c = canal;
			s = synthetiseur;
			canal = null;
			synthetiseur = null;
		}
		if (c != null) {
			try {
				c.allNotesOff();
			} catch (final RuntimeException ex) {
				DEBUG.OUT(ex);
			}
		}
		if (s != null) {
			try {
				s.close();
			} catch (final RuntimeException ex) {
				DEBUG.OUT(ex);
			}
		}
	}

}
